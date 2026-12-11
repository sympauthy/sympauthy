package com.sympauthy.api.ssf

import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.business.sharedsignals.SharedSignalsStream
import com.sympauthy.business.sharedsignals.SharedSignalsStreamManager
import jakarta.inject.Singleton

@Singleton
class StreamConfigurationResourceMapper {

    /**
     * [stream] as its configuration read answers it, issued by [issuer]. What the stream is delivered is what its
     * receiver requests, since a receiver may request only what this server sends.
     */
    fun toResource(stream: SharedSignalsStream, issuer: String): StreamConfigurationResource {
        val requested = SecurityEventType.subscribableTypes.filter { it in stream.sharedSignals.events }.map { it.uri }
        return StreamConfigurationResource(
            streamId = stream.id,
            issuer = issuer,
            audience = stream.client.id,
            eventsSupported = SecurityEventType.subscribableTypes.map { it.uri },
            eventsRequested = requested,
            eventsDelivered = requested,
            delivery = StreamDeliveryResource(
                method = PUSH_DELIVERY_METHOD,
                endpointUrl = stream.sharedSignals.endpoint.toString()
            ),
            minVerificationInterval = SharedSignalsStreamManager.MIN_VERIFICATION_INTERVAL.seconds
        )
    }
}
