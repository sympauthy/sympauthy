package com.sympauthy.business.sharedsignals

import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.data.sharedsignals.StreamVerificationRepository
import com.sympauthy.platform.isRowAlreadyThere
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
        return client.sharedSignalsReceiver?.let { SharedSignalsStream(client = client, receiver = it) }
    }

    /**
     * Queue a verification event carrying [state] for [stream], unless its client asked for one less than
     * [MIN_VERIFICATION_INTERVAL] ago, whichever instance it asked.
     *
     * Throws a recoverable [BusinessException] `ssf.verification.state_too_long` where [state] is longer than
     * [STATE_MAX_LENGTH] characters: it is stored with the event and signed into it at every attempt.
     *
     * The request is recorded and its event queued in one transaction, so that a request recorded is one whose event
     * leaves, and a request refused writes neither.
     */
    @Transactional
    open suspend fun requestVerification(stream: SharedSignalsStream, state: String?): VerificationRequestResult {
        if (state != null && state.length > STATE_MAX_LENGTH) {
            throw recoverableBusinessExceptionOf(
                "ssf.verification.state_too_long",
                "description.ssf.verification.state_too_long",
                "maxLength" to STATE_MAX_LENGTH.toString()
            )
        }
        val now = streamVerificationRepository.now()
        val due = now.minus(MIN_VERIFICATION_INTERVAL)
        val recorded = try {
            streamVerificationRepository.recordIfDue(stream.id, now, due)
        } catch (failure: Exception) {
            // H2's merge lets two first requests both insert the row, and refuses the second.
            if (!failure.isRowAlreadyThere()) throw failure
            0
        }
        if (recorded == 0) {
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

        /**
         * Number of characters the `state` of a verification request may hold, as many as a `return_state`.
         */
        const val STATE_MAX_LENGTH = 512
    }
}
