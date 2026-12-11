package com.sympauthy.business.receiver

import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.sharedsignals.QueuedSecurityEvent
import com.sympauthy.business.sharedsignals.QueuedSecurityEventMapper
import com.sympauthy.business.sharedsignals.SecurityEventTokenGenerator
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.business.token.LogoutTokenGenerator
import com.sympauthy.business.token.LogoutTokenManager
import com.sympauthy.business.token.QueuedLogoutToken
import com.sympauthy.business.token.QueuedLogoutTokenMapper
import com.sympauthy.client.backchannel.BackchannelLogoutClient
import com.sympauthy.client.sharedsignals.SecurityEventClient
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.config.receiver.ReceiversConfig
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.health.RefusedCallException
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.health.RemoteCallMonitor.Verdict
import com.sympauthy.platform.isRemoteFailure
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.queue.DeliveryAttempt
import com.sympauthy.platform.queue.QueueItem
import com.sympauthy.platform.queue.QueueItemDeliverer
import com.sympauthy.platform.remoteErrorType
import com.sympauthy.platform.remoteResponseOrNull
import com.sympauthy.platform.telemetry.Outcome
import com.sympauthy.platform.telemetry.QueueMetrics.Companion.UNCONFIGURED
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import java.time.Duration

/**
 * Delivers the callbacks queued for a [Receiver], each receiver a destination of its own: the logout tokens of
 * OpenID Connect Back-Channel Logout 1.0, and the Security Event Tokens of a client's OpenID Shared Signals stream.
 *
 * **A receiver's items wait while its circuit breaker is open**: nobody attempts them, and each is given up at its
 * expiry, as `docs/design/receivers.md` has it.
 *
 * **What the endpoint answered decides what becomes of a callback**, as `docs/design/grants.md` splits it for a
 * logout token and `docs/design/shared-signals.md` for a Security Event Token, alike: a `2xx` delivers it; a `408`, a
 * `429`, a `5xx`, a timeout and a connection failing retry it; every other answer gives it up. Every one of them but a
 * `2xx` degrades the receiver.
 */
@Singleton
class ReceiverDeliverer(
    @Inject private val uncheckedReceiversConfig: ReceiversConfig,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val clientManager: ClientManager,
    @Inject private val queuedLogoutTokenMapper: QueuedLogoutTokenMapper,
    @Inject private val logoutTokenGenerator: LogoutTokenGenerator,
    @Inject private val backchannelLogoutClient: BackchannelLogoutClient,
    @Inject private val queuedSecurityEventMapper: QueuedSecurityEventMapper,
    @Inject private val securityEventTokenGenerator: SecurityEventTokenGenerator,
    @Inject private val securityEventClient: SecurityEventClient,
    @Inject private val conditionMonitor: ConditionMonitor,
    @Inject private val remoteCallMonitor: RemoteCallMonitor
) : QueueItemDeliverer {

    private val logger = loggerForClass()

    /**
     * The destination of every receiver the configuration declares receiving a callback the queue delivers.
     */
    override val destinations: Set<String>
        get() = (uncheckedReceiversConfig as? EnabledReceiversConfig)?.receivers.orEmpty()
            .filter { it.receives(Callback.BACKCHANNEL_LOGOUT) || it.receives(Callback.SHARED_SIGNALS) }
            .mapTo(LinkedHashSet(), Receiver::queueDestination)

    override val kinds: Set<String> = setOf(LogoutTokenManager.KIND) + SecurityEventType.entries.map { it.kind }

    /**
     * Nobody waits on a page for a callback, so a poll takes it, and the cap on what an instance holds from its polls
     * bounds what a mass revocation posts to one receiver at once.
     */
    override val attemptsOnNudge: Boolean = false

    /**
     * Whether [destination] is a receiver's, the configuration declaring it or not: one it no longer declares is
     * still polled for, so that its items are given up.
     */
    override fun owns(destination: String): Boolean = Receiver.idOfQueueDestinationOrNull(destination) != null

    /**
     * Whether the breaker of the receiver [destination] names lets a call through now.
     */
    override fun isAttempting(destination: String): Boolean {
        val receiverId = Receiver.idOfQueueDestinationOrNull(destination) ?: return false
        return !conditionMonitor.isRefusing(Condition.Receiver(receiverId))
    }

    /**
     * Sign what [item] carries — a new logout token, or the Security Event Token it holds the claims of — and post it
     * to the endpoint its receiver declares now.
     *
     * An item whose receiver, callback, client or reference between them is gone is given up at once, counted with
     * [UNCONFIGURED], and so is a Security Event Token whose type the receiver no longer lists. One that cannot be read
     * or signed is given up as this server's own failure, unless the database failing is why, which hands it back for
     * a later poll.
     */
    override suspend fun attempt(item: QueueItem): DeliveryAttempt {
        val callback = try {
            readItem(item)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return failedOwn(item, failure, "it could not be read")
        }
        val receiver = findReceiverOrNull(item.destination, callback) ?: return givenUpUnconfigured(item)

        val push = try {
            prepare(callback, receiver)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return failedOwn(item, failure, "it could not be signed")
        } ?: return givenUpUnconfigured(item)

        val timeout = uncheckedAdvancedConfig.orThrow().clientEvents.timeout
        val status = try {
            remoteCallMonitor.observe(
                condition = Condition.Receiver(receiver.id),
                operation = push.operation,
                judge = { Outcome.Error(it.remoteErrorType()) },
                judgeResult = ::verdictOf
            ) {
                push.post(timeout)
            }
        } catch (_: RefusedCallException) {
            return DeliveryAttempt.Deferred
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return afterFailure(item, failure)
        }
        if (status in SUCCESSFUL) return DeliveryAttempt.Delivered
        logger.debug {
            "Gave up ${item.kind} ${item.id} (destination=${item.destination}): the endpoint answered $status, " +
                "which is not followed."
        }
        return DeliveryAttempt.Refused
    }

    private fun readItem(item: QueueItem): QueuedCallback {
        if (item.kind == LogoutTokenManager.KIND) {
            return QueuedCallback.LogoutToken(queuedLogoutTokenMapper.toQueuedLogoutToken(item.payload))
        }
        val type = requireNotNull(SecurityEventType.ofKindOrNull(item.kind)) {
            "No callback of kind ${item.kind} is delivered by this build."
        }
        return QueuedCallback.SecurityEvent(queuedSecurityEventMapper.toQueuedSecurityEvent(type, item.payload))
    }

    /**
     * The receiver [destination] names, where the configuration still declares it with the callback [callback] is
     * for, and the client it was queued for still references it.
     */
    private suspend fun findReceiverOrNull(destination: String, callback: QueuedCallback): Receiver? {
        val receiverId = Receiver.idOfQueueDestinationOrNull(destination) ?: return null
        val client = clientManager.findClientByIdOrNull(callback.clientId) ?: return null
        return client.receivers.firstOrNull { it.id == receiverId && it.receives(callback.callback) }
    }

    /**
     * The request posting [callback] to [receiver], signed now, or null where the receiver no longer lists the type
     * of the Security Event Token [callback] holds. A verification event is listed by no receiver, and is sent to the
     * one its client asked of.
     */
    private suspend fun prepare(callback: QueuedCallback, receiver: Receiver): Push? = when (callback) {
        is QueuedCallback.LogoutToken -> {
            val endpoint = receiver.backchannelLogout?.uri
            val logoutToken = logoutTokenGenerator.generateLogoutToken(callback.token)
            endpoint?.let {
                Push(LOGOUT_OPERATION) { timeout -> backchannelLogoutClient.postLogoutToken(it, logoutToken, timeout) }
            }
        }
        is QueuedCallback.SecurityEvent -> {
            val sharedSignals = receiver.sharedSignals
            val type = callback.event.type
            if (sharedSignals == null || (type.subscribable && type !in sharedSignals.events)) {
                null
            } else {
                val token = securityEventTokenGenerator.generateSecurityEventToken(callback.event)
                Push(PUSH_OPERATION) { timeout ->
                    securityEventClient.pushSecurityEvent(
                        sharedSignals.endpoint, token, sharedSignals.authorizationHeader, timeout
                    )
                }
            }
        }
    }

    /**
     * A `2xx` is the receiver taking the token; a `3xx`, not followed, is the endpoint the deployment declared not
     * being the one answering, which is the receiver unwell.
     */
    private fun verdictOf(status: Int): Verdict =
        if (status in SUCCESSFUL) Verdict.SUCCESS else Verdict(Outcome.Error(status.toString()))

    /**
     * What becomes of [item] once its attempt failed with [failure]: retried where the endpoint is unwell or asks to
     * be tried later, given up where it answered anything else, and given up as this server's own failure where
     * the request never reached it.
     *
     * That last failure is written at WARN without being handed to [ConditionMonitor.absorb]: the call it ended was
     * reported to the receiver's condition, which would have it absorbed and the item tried again at every poll.
     */
    private fun afterFailure(item: QueueItem, failure: Exception): DeliveryAttempt {
        val status = failure.remoteResponseOrNull()?.code()
        return when {
            status == null && failure.isRemoteFailure() -> DeliveryAttempt.Retry
            status == null -> givenUpOwn(item, failure, "it could not be posted")
            status in RETRIED -> DeliveryAttempt.Retry
            else -> {
                logger.debug {
                    "Gave up ${item.kind} ${item.id} (destination=${item.destination}): the endpoint answered " +
                        "$status."
                }
                DeliveryAttempt.Refused
            }
        }
    }

    private fun givenUpUnconfigured(item: QueueItem): DeliveryAttempt {
        logger.debug {
            "Gave up ${item.kind} ${item.id} (destination=${item.destination}): its receiver, its callback, its " +
                "client or the reference between them is no longer configured."
        }
        return DeliveryAttempt.Failed(Outcome.Error(UNCONFIGURED))
    }

    /**
     * [item] given up for a [failure] of this server's own, written at WARN, or handed back where the failure is a
     * condition's, which says so once.
     */
    private fun failedOwn(item: QueueItem, failure: Exception, reason: String): DeliveryAttempt {
        if (conditionMonitor.absorb(failure)) return DeliveryAttempt.Deferred
        return givenUpOwn(item, failure, reason)
    }

    private fun givenUpOwn(item: QueueItem, failure: Exception, reason: String): DeliveryAttempt {
        logger.warn(failure) { "Gave up ${item.kind} ${item.id} (destination=${item.destination}): $reason." }
        return DeliveryAttempt.Failed(failure.toOutcome())
    }

    companion object {
        /**
         * The operation a logout token posted to a receiver is recorded under.
         */
        const val LOGOUT_OPERATION = "logout"

        /**
         * The operation a Security Event Token pushed to a receiver is recorded under.
         */
        const val PUSH_OPERATION = "push"

        private val SUCCESSFUL = 200..299

        /**
         * The answers asking to be tried later, `408` and `429`, and every `5xx`.
         */
        private val RETRIED = setOf(408, 429) + (500..599)
    }
}

/**
 * What an item of a receiver's destination carries, read from its payload.
 */
private sealed interface QueuedCallback {
    val clientId: String
    val callback: Callback

    data class LogoutToken(val token: QueuedLogoutToken) : QueuedCallback {
        override val clientId: String get() = token.clientId
        override val callback: Callback get() = Callback.BACKCHANNEL_LOGOUT
    }

    data class SecurityEvent(val event: QueuedSecurityEvent) : QueuedCallback {
        override val clientId: String get() = event.clientId
        override val callback: Callback get() = Callback.SHARED_SIGNALS
    }
}

/**
 * A callback signed and ready to post, under the [operation] its attempt is recorded under.
 */
private class Push(
    val operation: String,
    val post: suspend (timeout: Duration) -> Int
)
