package com.sympauthy.api.flow.step.totpchallenge

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.flow.util.STEP_BACK_URL_DESCRIPTION
import com.sympauthy.api.flow.util.STEP_CANCEL_URL_DESCRIPTION
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Step asking the end-user for the TOTP code their authenticator shows."
)
@Serdeable
data class TotpChallengeFlowResource(
    @get:Schema(name = "cancel_url", description = STEP_CANCEL_URL_DESCRIPTION)
    @get:JsonProperty("cancel_url")
    val cancelUrl: String? = null,
    @get:Schema(name = "back_url", description = STEP_BACK_URL_DESCRIPTION)
    @get:JsonProperty("back_url")
    val backUrl: String? = null
)
