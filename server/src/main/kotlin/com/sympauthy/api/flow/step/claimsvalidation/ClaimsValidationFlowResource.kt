package com.sympauthy.api.flow.step.claimsvalidation

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.util.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_CODE_LENGTH_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Validation code the claims validation step expects the end-user to enter, or the " +
        "`redirect_url` to send the browser to instead. " + STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class ClaimsValidationFlowResource(

    @get:Schema(
        name = "media",
        description = "Media the request asked about.",
        allowableValues = ["email", "sms"]
    )
    @get:JsonProperty("media")
    val media: String,

    @get:Schema(
        name = "code",
        description = "Validation code sent to the end-user through `media`. Absent when `redirect_url` is " +
            "present.",
    )
    @get:JsonProperty("code")
    val code: ValidationCodeResource? = null,

    @get:Schema(
        name = "code_length",
        description = STEP_CODE_LENGTH_DESCRIPTION + " Absent when `redirect_url` is present.",
        example = "6"
    )
    @get:JsonProperty("code_length")
    val codeLength: Int? = null,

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
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when a validation code is expected through " +
            "`media`."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
