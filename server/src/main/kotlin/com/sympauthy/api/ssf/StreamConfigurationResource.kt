package com.sympauthy.api.ssf

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Configuration of the client's stream, as OpenID Shared Signals Framework 1.0 §8.1.1 defines it. " +
        "It is declared in this server's configuration, and never carries the authorization header events are " +
        "pushed with.",
    externalDocs = ExternalDocumentation(
        description = "OpenID Shared Signals Framework 1.0, §8.1.1",
        url = "https://openid.net/specs/openid-sharedsignals-framework-1_0.html#section-8.1.1"
    )
)
@Serdeable
data class StreamConfigurationResource(
    @get:Schema(description = "Identifier of the stream, which is the client's identifier.")
    @get:JsonProperty("stream_id")
    val streamId: String,
    @get:Schema(description = "Issuer of every event of the stream, `auth.issuer`.")
    @get:JsonProperty("iss")
    val issuer: String,
    @get:Schema(description = "Audience of every event of the stream, which is the client's identifier.")
    @get:JsonProperty("aud")
    val audience: String,
    @get:ArraySchema(
        arraySchema = Schema(description = "Every event type this server sends to a stream."),
        schema = Schema(
            allowableValues = [
                "https://schemas.openid.net/secevent/caep/event-type/session-revoked",
                "https://schemas.openid.net/secevent/caep/event-type/credential-change"
            ]
        )
    )
    @get:JsonProperty("events_supported")
    val eventsSupported: List<String>,
    @get:ArraySchema(
        arraySchema = Schema(description = "Event types the receiver the stream is pushed to is declared to take."),
        schema = Schema(
            allowableValues = [
                "https://schemas.openid.net/secevent/caep/event-type/session-revoked",
                "https://schemas.openid.net/secevent/caep/event-type/credential-change"
            ]
        )
    )
    @get:JsonProperty("events_requested")
    val eventsRequested: List<String>,
    @get:ArraySchema(
        arraySchema = Schema(description = "Event types the stream is sent, which are the ones requested."),
        schema = Schema(
            allowableValues = [
                "https://schemas.openid.net/secevent/caep/event-type/session-revoked",
                "https://schemas.openid.net/secevent/caep/event-type/credential-change"
            ]
        )
    )
    @get:JsonProperty("events_delivered")
    val eventsDelivered: List<String>,
    @get:Schema(description = "How the events are delivered.")
    @get:JsonProperty("delivery")
    val delivery: StreamDeliveryResource,
    @get:Schema(description = "Least number of seconds between two verification events the client asks for.")
    @get:JsonProperty("min_verification_interval")
    val minVerificationInterval: Long
)

@Schema(description = "How the events of a stream are delivered: pushed, RFC 8935, to the receiver's endpoint.")
@Serdeable
data class StreamDeliveryResource(
    @get:Schema(description = "The delivery method, push.", allowableValues = [PUSH_DELIVERY_METHOD])
    @get:JsonProperty("method")
    val method: String,
    @get:Schema(description = "Endpoint the events are pushed to.")
    @get:JsonProperty("endpoint_url")
    val endpointUrl: String
)

@Schema(description = "Status of the client's stream, as OpenID Shared Signals Framework 1.0 §8.1.2 defines it.")
@Serdeable
data class StreamStatusResource(
    @get:Schema(description = "Identifier of the stream.")
    @get:JsonProperty("stream_id")
    val streamId: String,
    @get:Schema(
        description = "Status of the stream. A stream this server transmits is never paused nor disabled.",
        allowableValues = ["enabled"]
    )
    @get:JsonProperty("status")
    val status: String
)

@Schema(description = "Request for a verification event, as OpenID Shared Signals Framework 1.0 §8.1.4.2 defines it.")
@Serdeable
data class StreamVerificationInputResource(
    @get:Schema(description = "Identifier of the stream to send the verification event to. Required.")
    @get:JsonProperty("stream_id")
    val streamId: String? = null,
    @get:Schema(
        description = "Value the verification event carries back as its `state`, at most 512 characters. When " +
            "absent, it carries none."
    )
    @get:JsonProperty("state")
    val state: String? = null
)

/**
 * The URN of push delivery, RFC 8935, as OpenID Shared Signals Framework 1.0 names a delivery method.
 */
const val PUSH_DELIVERY_METHOD = "urn:ietf:rfc:8935"
