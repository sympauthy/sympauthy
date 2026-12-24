package com.sympauthy.api.admin.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A step of an interactive flow session, how far the session got with it, and the values " +
            "the session holds for it."
)
@Serdeable
data class AdminInteractiveFlowSessionStepProgressResource(
    @get:Schema(
        description = "The step.",
        allowableValues = [
            "confirm", "sign_in", "sign_up", "consent", "claims", "claims_validation", "mfa_enrollment",
            "totp_enrollment",
            "passkey_enrollment", "mfa_challenge", "totp_challenge", "passkey_challenge", "reauthentication",
            "link_provider", "password_reset", "password_reset_validation", "password_reset_choice"
        ]
    )
    @get:JsonProperty("step")
    val step: String,
    @get:Schema(
        description = "How far the session got with the step. `current` is the step the end-user is at, " +
                "and no step is `current` once the session completed, failed or was cancelled. `pending` " +
                "is a step neither completed nor current.",
        allowableValues = ["completed", "current", "pending"]
    )
    @get:JsonProperty("status")
    val status: String,
    @get:Schema(
        description = "Values the session holds for the step, each named by a code, for debugging."
    )
    @get:JsonProperty("debug")
    val debug: List<AdminInteractiveFlowSessionDebugInformationResource>
)
