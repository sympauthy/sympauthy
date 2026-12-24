package com.sympauthy.api.flow.step.consent

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Scopes the consent step asks the end-user to consent to, or the `redirect_url` to send the " +
        "browser to instead. " + STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class ConsentFlowResource(
    @get:ArraySchema(
        arraySchema = Schema(
            description = "Identifiers of the scopes the end-user is asked to consent to, which the page translates. " +
                "Accepting consents to every one of them. `offline_access` is never among them. Absent when " +
                "`redirect_url` is present."
        )
    )
    val scopes: List<String>? = null,
    @get:Schema(
        name = "cancel_url",
        description = STEP_CANCEL_URL_DESCRIPTION + " Declining the scopes is leaving the flow through it. Absent " +
            "too when `redirect_url` is present."
    )
    @get:JsonProperty("cancel_url")
    val cancelUrl: String? = null,
    @get:Schema(
        name = "back_url",
        description = STEP_BACK_URL_DESCRIPTION + " Absent too when `redirect_url` is present."
    )
    @get:JsonProperty("back_url")
    val backUrl: String? = null,
    @get:Schema(
        name = "redirect_url",
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when scopes are waiting for the end-user's consent."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
