package com.sympauthy.api.flow.step.signin

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "The provider an interactive flow session will link to the account the end-user is proving."
)
@Serdeable
data class LinkProviderReferenceResource(
    @get:Schema(description = "Identifier of the provider.")
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(description = "Name of the provider, as the configuration gives it.")
    @get:JsonProperty("name")
    val name: String
)
