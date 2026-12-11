package com.sympauthy.api.admin.receiver

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A server the configuration declares as receiving callbacks about the clients referencing it, " +
            "without its credentials."
)
@Serdeable
data class AdminReceiverResource(
    @get:Schema(description = "Identifier of the receiver.")
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(
        description = "URL this server sends the `authorization` callback to. Absent unless `callbacks` holds " +
                "`authorization`."
    )
    @get:JsonProperty("url")
    val url: String?,
    @get:ArraySchema(
        arraySchema = Schema(
            description = "Callbacks the receiver receives, for every client referencing it."
        ),
        schema = Schema(allowableValues = ["authorization", "backchannel_logout", "shared_signals"])
    )
    @get:JsonProperty("callbacks")
    val callbacks: List<String>,
    @get:Schema(
        description = "Where the `backchannel_logout` callback posts its logout tokens. Absent unless `callbacks` " +
                "holds `backchannel_logout`."
    )
    @get:JsonProperty("backchannel_logout")
    val backchannelLogout: AdminReceiverBackchannelLogoutResource?,
    @get:Schema(
        description = "Where the `shared_signals` callback pushes the events of the stream of every client " +
                "referencing the receiver, without the authorization header it pushes them with. Absent unless " +
                "`callbacks` holds `shared_signals`."
    )
    @get:JsonProperty("shared_signals")
    val sharedSignals: AdminReceiverSharedSignalsResource? = null
)

@Schema(description = "Where a receiver is posted the logout tokens of OpenID Connect Back-Channel Logout 1.0.")
@Serdeable
data class AdminReceiverBackchannelLogoutResource(
    @get:Schema(description = "Endpoint the logout tokens of every client referencing the receiver are posted to.")
    @get:JsonProperty("uri")
    val uri: String
)

@Schema(description = "Where a receiver is pushed the events of OpenID Shared Signals, and which.")
@Serdeable
data class AdminReceiverSharedSignalsResource(
    @get:Schema(description = "URL the events of every client referencing the receiver are pushed to.")
    @get:JsonProperty("endpoint")
    val endpoint: String,
    @get:ArraySchema(
        arraySchema = Schema(description = "URIs of the event types the receiver is pushed."),
        schema = Schema(
            allowableValues = [
                "https://schemas.openid.net/secevent/caep/event-type/session-revoked",
                "https://schemas.openid.net/secevent/caep/event-type/credential-change"
            ]
        )
    )
    @get:JsonProperty("events")
    val events: List<String>
)
