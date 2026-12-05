package com.sympauthy.api.flow.step.totpchallenge

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.util.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Step asking the end-user for the TOTP code their authenticator shows, or the `redirect_url` to " +
        "send the browser to instead. " + STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class TotpChallengeFlowResource(
    @get:Schema(
        name = "cancel_url",
        description = STEP_CANCEL_URL_DESCRIPTION + " Absent too when `redirect_url` is present."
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
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when the TOTP challenge is waiting for a code."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
