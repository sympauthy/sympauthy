package com.sympauthy.business.token

import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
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
    @Inject private val clientManager: ClientManager,
    @Inject private val generatedClaimsManager: GeneratedClaimsManager,
    @Inject private val queuedLogoutTokenMapper: QueuedLogoutTokenMapper,
    @Inject private val queueManager: QueueManager
) {

    /**
     * Whether a revoked grant of the client [clientId] sends a logout token: one of the receivers it references
     * declares [Callback.BACKCHANNEL_LOGOUT]. A client the configuration no longer declares sends none.
     */
    suspend fun isSentFor(clientId: String): Boolean = listReceivers(clientId).isNotEmpty()

    /**
     * Queue a logout token naming [grant], in the transaction the caller runs in, for every receiver of its client
     * declaring [Callback.BACKCHANNEL_LOGOUT], each worth delivering until [expirationDate], or for ever where it is
     * null. A grant naming no person sends none.
     *
     * The caller writes it inside the transaction of the revocation, so that a revocation that rolls back takes its
     * logout tokens with it, and one that commits leaves them to be delivered whatever becomes of this instance.
     */
    suspend fun queueLogoutTokens(grant: Grant, expirationDate: LocalDateTime?) {
        val userId = grant.userId ?: return
        val receivers = listReceivers(grant.clientId)
        if (receivers.isEmpty()) return
        val payload = queuedLogoutTokenMapper.toPayload(
            QueuedLogoutToken(
                clientId = grant.clientId,
                subject = generatedClaimsManager.computeSubject(userId),
                sessionId = grant.id.toString()
            )
        )
        // Measured against this instance's clock, as the expiry of every token under the grant was written.
        val maxAge = expirationDate?.let { Duration.between(LocalDateTime.now(), it).coerceAtLeast(Duration.ZERO) }
        receivers.forEach { receiver ->
            queueManager.enqueue(
                destination = receiver.queueDestination,
                kind = KIND,
                payload = payload,
                maxAge = maxAge
            )
        }
    }

    private suspend fun listReceivers(clientId: String): List<Receiver> =
        clientManager.findClientByIdOrNull(clientId)?.receivers.orEmpty()
            .filter { it.receives(Callback.BACKCHANNEL_LOGOUT) }

    companion object {
        /**
         * The kind a logout token is queued and counted under.
         */
        const val KIND = "backchannel_logout"
    }
}
