package com.sympauthy.api.flow.step.passkeychallenge

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.PasskeyRequestOptionsResource
import com.sympauthy.api.flow.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Step asking the end-user for one of their passkeys, or the `redirect_url` to send the browser " +
        "to instead. " + STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class PasskeyChallengeFlowResource(
    @get:Schema(
        name = "passkey",
        description = "Options asking for one of the passkeys of the user. Absent when `redirect_url` is present."
    )
    @get:JsonProperty("passkey")
    val passkey: PasskeyRequestOptionsResource? = null,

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
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when the step is waiting for a passkey."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
