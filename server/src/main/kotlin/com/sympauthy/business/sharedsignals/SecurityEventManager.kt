package com.sympauthy.business.sharedsignals

import com.sympauthy.business.audit.AuditEvent
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.grant.Grant
import com.sympauthy.data.consent.ConsentRepository
import com.sympauthy.platform.queue.NewQueueItem
import com.sympauthy.platform.queue.QueueManager
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Queues the Security Event Tokens of OpenID Shared Signals a client's stream is pushed, each drawn from the event the
 * record holds for the change causing it. The record is in charge of them: the method recording that event hands it
 * here, in its transaction, for the queue to deliver once it has committed. Which events exist, which clients hear of
 * each and how long each is worth delivering is `docs/design/shared-signals.md`.
 *
 * It reads the consents through their repository rather than through their manager, which records events, which
 * queue events here.
 */
@Singleton
class SecurityEventManager(
    @Inject private val clientManager: ClientManager,
    @Inject private val consentRepository: ConsentRepository,
    @Inject private val generatedClaimsManager: GeneratedClaimsManager,
    @Inject private val queuedSecurityEventMapper: QueuedSecurityEventMapper,
    @Inject private val queueManager: QueueManager
) {

    /**
     * Queue, in the transaction the caller runs in, a `session-revoked` drawn from each Logoff [logoffs] maps a grant
     * to, to the stream of the grant's client where it lists the event, worth delivering until the date
     * [lapseDates] maps the grant's id to, or for ever where it is null.
     *
     * A client the configuration no longer declares is told nothing: its grants are still revoked, and nothing
     * would deliver to it.
     */
    suspend fun queueSessionRevoked(logoffs: Map<Grant, AuditEvent>, lapseDates: Map<UUID, LocalDateTime?>) {
        if (logoffs.isEmpty()) return
        // Measured against this instance's clock, as the expiry of every token under the grant was written.
        val now = LocalDateTime.now()
        val issueDate = Instant.now()
        val newItems = logoffs.entries.groupBy { it.key.clientId }.flatMap { (clientId, revoked) ->
            val client = clientManager.findClientByIdOrNull(clientId)
                ?.takeIf { isSentFor(it, SecurityEventType.SESSION_REVOKED) }
                ?: return@flatMap emptyList()
            val receiver = client.sharedSignalsReceiver ?: return@flatMap emptyList()
            revoked.mapNotNull { (grant, logoff) ->
                val userId = logoff.userIdOrNull() ?: return@mapNotNull null
                val event = QueuedSessionRevoked(
                    clientId = client.id,
                    id = UUID.randomUUID().toString(),
                    issueDate = issueDate,
                    transactionId = logoff.correlationId.toString(),
                    subject = generatedClaimsManager.computeSubject(userId),
                    eventDate = logoff.eventDate,
                    initiatingEntity = InitiatingEntity.of(logoff.actor),
                    sessionId = grant.id.toString()
                )
                NewQueueItem(
                    destination = receiver.queueDestination,
                    kind = event.type.kind,
                    payload = queuedSecurityEventMapper.toPayload(event),
                    maxAge = lapseDates[grant.id]?.let { Duration.between(now, it).coerceAtLeast(Duration.ZERO) }
                )
            }
        }
        queueManager.enqueueAll(newItems)
    }

    /**
     * Queue a `credential-change` saying [changeType] was done to a credential of [credentialType], drawn from
     * [recorded], the event the record holds for the change, to the stream of every client whose audience the
     * person consented to.
     *
     * The consents are counted as the change's transaction leaves them: inside [withCredentialChangesHeld], once its
     * block has written every consent it writes, and otherwise at once, in the transaction the caller runs in.
     */
    suspend fun queueCredentialChange(
        recorded: AuditEvent,
        credentialType: CredentialType,
        changeType: CredentialChangeType
    ) {
        val change = CredentialChange(recorded, credentialType, changeType)
        val held = coroutineContext[HeldCredentialChanges]
        if (held != null) {
            held.changes.add(change)
        } else {
            queueCredentialChanges(listOf(change))
        }
    }

    /**
     * Run [block], holding back every `credential-change` it queues until it has returned, so that a consent it
     * writes after the change is counted. Run inside the transaction [block] writes in, the events are written in
     * it too.
     *
     * A block nested in another leaves the outer one to queue them.
     */
    suspend fun <T> withCredentialChangesHeld(block: suspend () -> T): T {
        if (coroutineContext[HeldCredentialChanges] != null) return block()
        val held = HeldCredentialChanges()
        val result = withContext(held) { block() }
        queueCredentialChanges(held.changes.toList())
        return result
    }

    private suspend fun queueCredentialChanges(changes: List<CredentialChange>) {
        if (changes.isEmpty()) return
        val clients = clientManager.listClients().filter { isSentFor(it, SecurityEventType.CREDENTIAL_CHANGE) }
        if (clients.isEmpty()) return
        val issueDate = Instant.now()
        val newItems = changes.flatMap { change ->
            val userId = change.recorded.userIdOrNull() ?: return@flatMap emptyList()
            val audienceIds = consentRepository.findByUserIdAndRevokedAtIsNull(userId).map { it.audienceId }.toSet()
            clients.filter { it.audience.id in audienceIds }.mapNotNull { client ->
                val receiver = client.sharedSignalsReceiver ?: return@mapNotNull null
                val event = QueuedCredentialChange(
                    clientId = client.id,
                    id = UUID.randomUUID().toString(),
                    issueDate = issueDate,
                    transactionId = change.recorded.correlationId.toString(),
                    subject = generatedClaimsManager.computeSubject(userId),
                    eventDate = change.recorded.eventDate,
                    initiatingEntity = InitiatingEntity.of(change.recorded.actor),
                    credentialType = change.credentialType,
                    changeType = change.changeType
                )
                NewQueueItem(
                    destination = receiver.queueDestination,
                    kind = event.type.kind,
                    payload = queuedSecurityEventMapper.toPayload(event),
                    // A risk platform missing a credential change misses the one fact it is for.
                    maxAge = null
                )
            }
        }
        queueManager.enqueueAll(newItems)
    }

    /**
     * Queue, in the transaction the caller runs in, the verification event the client of [stream] asked for,
     * carrying [state], worth delivering for [VERIFICATION_MAX_AGE].
     */
    suspend fun queueVerification(stream: SharedSignalsStream, state: String?) {
        val event = QueuedVerification(
            clientId = stream.client.id,
            id = UUID.randomUUID().toString(),
            issueDate = Instant.now(),
            state = state
        )
        queueManager.enqueue(
            destination = stream.receiver.queueDestination,
            kind = event.type.kind,
            payload = queuedSecurityEventMapper.toPayload(event),
            maxAge = VERIFICATION_MAX_AGE
        )
    }

    private fun isSentFor(client: Client, type: SecurityEventType): Boolean =
        client.sharedSignalsReceiver?.sharedSignals?.events?.contains(type) == true

    /**
     * The account this event is about, which every event a Shared Signals event is drawn from names.
     */
    private fun AuditEvent.userIdOrNull(): UUID? = user?.uid?.let(UUID::fromString)

    /**
     * The `event_timestamp` of an event drawn from this one, which is its `time`, read as OCSF's is.
     */
    private val AuditEvent.eventDate: Instant
        get() = time.toInstant(ZoneOffset.UTC)

    private data class CredentialChange(
        val recorded: AuditEvent,
        val credentialType: CredentialType,
        val changeType: CredentialChangeType
    )

    private class HeldCredentialChanges : AbstractCoroutineContextElement(HeldCredentialChanges) {
        val changes: MutableList<CredentialChange> = Collections.synchronizedList(mutableListOf())

        companion object Key : CoroutineContext.Key<HeldCredentialChanges>
    }

    companion object {
        /**
         * How long a verification event stays worth delivering after it was asked for.
         */
        val VERIFICATION_MAX_AGE: Duration = Duration.ofMinutes(10)
    }
}
