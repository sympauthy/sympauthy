package com.sympauthy.api.flow.step.totpenrollment

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.util.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_CANCEL_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_REDIRECT_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_URL_STATE_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Secret of a TOTP enrollment, in the two forms an authenticator takes, or the `redirect_url` to " +
        "send the browser to instead. " + STEP_URL_STATE_DESCRIPTION
)
@Serdeable
data class TotpEnrollDataFlowResource(
    @get:Schema(
        name = "uri",
        description = "URL of the `otpauth` scheme carrying the issuer, a label naming the user and the " +
            "secret, to render as a QR code for an authenticator to scan. Absent when `redirect_url` is present."
    )
    @get:JsonProperty("uri")
    val uri: String? = null,

    @get:Schema(
        name = "secret",
        description = "Secret, encoded in Base32, for an end-user typing it into an authenticator. Absent when " +
            "`redirect_url` is present."
    )
    @get:JsonProperty("secret")
    val secret: String? = null,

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
        description = STEP_REDIRECT_URL_DESCRIPTION + " Absent when the TOTP enrollment is waiting for its " +
            "confirmation."
    )
    @get:JsonProperty("redirect_url")
    val redirectUrl: String? = null
)
