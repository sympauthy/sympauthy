package com.sympauthy.api.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Where to send the browser next."
)
@Serdeable
data class SimpleFlowResource(
    @get:Schema(
        name = "redirect_url",
        description = FLOW_REDIRECT_URL_DESCRIPTION
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String
)
