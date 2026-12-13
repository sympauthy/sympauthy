package com.sympauthy.api.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "What the UI says of the browser it runs in, for every step of the interactive flow session to " +
        "offer what that browser can use."
)
@Serdeable
data class SessionContextInputResource(
    @get:Schema(
        description = "Whether the browser the UI runs in can use a passkey. Where it is `false`, the steps still to " +
            "be decided offer no passkey, and a passkey step the interactive flow session already stands on stays. " +
            "When absent, or `null`, nothing changes."
    )
    @get:JsonProperty("passkey")
    val passkey: Boolean? = null
)
