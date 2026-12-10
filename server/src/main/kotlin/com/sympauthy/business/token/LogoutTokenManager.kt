package com.sympauthy.business.token

import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration
import java.time.LocalDateTime

/**
 * Queues the logout tokens of OpenID Connect Back-Channel Logout 1.0 a revoked grant sends to the receivers of its
 * client, for the queue to deliver once the revocation has committed. When one is sent, and what it names, is
 * `docs/design/grants.md`.
 */
@Singleton
class LogoutTokenManager(
    @Inject private val generatedClaimsManager: GeneratedClaimsManager,
    @Inject private val queuedLogoutTokenMapper: QueuedLogoutTokenMapper,
    @Inject private val queueManager: QueueManager
) {

    /**
     * Whether a revoked grant of [client] sends a logout token: one of the receivers it references declares
     * [Callback.BACKCHANNEL_LOGOUT].
     */
    suspend fun isSentFor(client: Client): Boolean = listReceivers(client).isNotEmpty()

    /**
     * Queue, in the transaction the caller runs in, a logout token naming each grant [expirationDates] holds for
     * every receiver of [client] declaring [Callback.BACKCHANNEL_LOGOUT], each worth delivering until the date the
     * grant is mapped to, or for ever where it is null. Every grant is [client]'s, and one naming no person sends
     * none.
     *
     * A revocation that rolls back takes the logout tokens written in its transaction with it, and one that commits
     * leaves them to be delivered whatever becomes of this instance.
     */
    suspend fun queueLogoutTokens(client: Client, expirationDates: Map<Grant, LocalDateTime?>) {
        val receivers = listReceivers(client)
        if (receivers.isEmpty()) return
        // Measured against this instance's clock, as the expiry of every token under the grant was written.
        val now = LocalDateTime.now()
        val newItems = expirationDates.flatMap { (grant, expirationDate) ->
            val userId = grant.userId ?: return@flatMap emptyList()
            val payload = queuedLogoutTokenMapper.toPayload(
                QueuedLogoutToken(
                    clientId = client.id,
                    subject = generatedClaimsManager.computeSubject(userId),
                    sessionId = grant.id.toString()
                )
            )
            val maxAge = expirationDate?.let { Duration.between(now, it).coerceAtLeast(Duration.ZERO) }
            receivers.map { receiver ->
                NewQueueItem(destination = receiver.queueDestination, kind = KIND, payload = payload, maxAge = maxAge)
            }
        }
        queueManager.enqueueAll(newItems)
    }

    private fun listReceivers(client: Client): List<Receiver> =
        client.receivers.filter { it.receives(Callback.BACKCHANNEL_LOGOUT) }

    companion object {
        /**
         * The kind a logout token is queued and counted under.
         */
        const val KIND = "backchannel_logout"
    }
}
