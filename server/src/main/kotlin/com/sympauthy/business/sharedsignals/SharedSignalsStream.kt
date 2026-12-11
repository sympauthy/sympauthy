package com.sympauthy.business.sharedsignals

import com.sympauthy.business.client.Client
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverSharedSignals

/**
 * The stream of [client], pushed to [receiver], the one of its receivers declaring the `shared-signals` callback. Its
 * identifier, and its `aud`, is the client's id.
 */
data class SharedSignalsStream(
    val client: Client,
    val receiver: Receiver
) {
    init {
        require(receiver.sharedSignals != null) { "Receiver ${receiver.id} declares no shared-signals callback." }
    }

    val id: String
        get() = client.id

    /**
     * What [receiver] declares for the callback.
     */
    val sharedSignals: ReceiverSharedSignals
        get() = checkNotNull(receiver.sharedSignals)
}

/**
 * What became of a client's request for a verification event.
 */
sealed interface VerificationRequestResult {

    /**
     * The event was queued.
     */
    data object Accepted : VerificationRequestResult

    /**
     * The client asked within the stream's interval, and may ask again in [retryAfterSeconds].
     */
    data class TooEarly(val retryAfterSeconds: Long) : VerificationRequestResult
}
