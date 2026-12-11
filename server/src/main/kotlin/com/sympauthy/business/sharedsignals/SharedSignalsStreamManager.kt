package com.sympauthy.business.sharedsignals

import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.data.sharedsignals.StreamVerificationRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration

/**
 * Answers what a client reads of its stream at the stream endpoints, and accepts the verification events it asks for,
 * as `docs/design/shared-signals.md` has a stream read and verified. Nothing here changes a stream: it is the
 * configuration's.
 */
@Singleton
open class SharedSignalsStreamManager(
    @Inject private val clientManager: ClientManager,
    @Inject private val streamVerificationRepository: StreamVerificationRepository,
    @Inject private val securityEventManager: SecurityEventManager
) {

    /**
     * Whether this server transmits: some client references a receiver declaring the `shared-signals` callback.
     */
    suspend fun isTransmitting(): Boolean = clientManager.listClients().any { it.sharedSignalsReceiver != null }

    /**
     * The stream of [client], or null where none of its receivers declares the `shared-signals` callback.
     */
    fun findStreamOrNull(client: Client): SharedSignalsStream? {
        val receiver = client.sharedSignalsReceiver ?: return null
        val sharedSignals = receiver.sharedSignals ?: return null
        return SharedSignalsStream(client = client, receiver = receiver, sharedSignals = sharedSignals)
    }

    /**
     * Queue a verification event carrying [state] for [stream], unless its client asked for one less than
     * [MIN_VERIFICATION_INTERVAL] ago, whichever instance it asked.
     *
     * The request is recorded and its event queued in one transaction, so that a request recorded is one whose event
     * leaves, and a request refused writes neither.
     */
    @Transactional
    open suspend fun requestVerification(stream: SharedSignalsStream, state: String?): VerificationRequestResult {
        val now = streamVerificationRepository.now()
        val due = now.minus(MIN_VERIFICATION_INTERVAL)
        if (streamVerificationRepository.recordIfDue(stream.id, now, due) == 0) {
            val lastRequestDate = streamVerificationRepository.findById(stream.id)?.requestDate ?: due
            val left = Duration.between(now, lastRequestDate.plus(MIN_VERIFICATION_INTERVAL))
            // Rounded up, so that a client waiting what it was told is not refused again.
            val retryAfterSeconds = (left.toMillis() + 999) / 1000
            return VerificationRequestResult.TooEarly(retryAfterSeconds.coerceAtLeast(1))
        }
        securityEventManager.queueVerification(stream, state)
        return VerificationRequestResult.Accepted
    }

    companion object {
        /**
         * How long a client waits between two verification events, counted from the last one accepted: each makes
         * this server push to the client's receiver, which a client could otherwise have it do in a loop.
         */
        val MIN_VERIFICATION_INTERVAL: Duration = Duration.ofSeconds(60)
    }
}
