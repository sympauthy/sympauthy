package com.sympauthy.api.flow.step.consent

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Scopes the consent page showed the end-user when they accepted."
)
@Serdeable
data class ConsentInputResource(
    @get:ArraySchema(
        arraySchema = Schema(
            description = "Identifiers of the scopes the page showed, as `GET /api/v1/flow/consent` listed them. " +
                "When the step now asks about a scope not among them, the request is refused with " +
                "`flow.consent.scopes_changed` and the page is to be read again. When absent, the request is " +
                "refused with `flow.consent.missing_scopes`."
        )
    )
    @get:JsonProperty("scopes")
    val scopes: List<String>?
)
