package com.sympauthy.api.admin.flow

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(
    description = "An interactive flow session, as the collection lists it."
)
@Serdeable
data class AdminInteractiveFlowSessionSummaryResource(
    @get:Schema(description = "Identifier of the interactive flow session.")
    @get:JsonProperty("id")
    val id: UUID,
    @get:Schema(
        description = "What became of the interactive flow session. `expired` is a session still ongoing " +
                "when its `expiration_date` passed.",
        allowableValues = ["ongoing", "completed", "cancelled", "failed", "expired"]
    )
    @get:JsonProperty("status")
    val status: String,
    @get:Schema(
        description = "Type of flow the interactive flow session runs, decided when it started, as the `flow_type` " +
                "criterion of this collection takes it.",
        allowableValues = ["oauth2_authorize", "mfa_enrollment", "link_provider"]
    )
    @get:JsonProperty("flow_type")
    val flowType: String,
    @get:Schema(
        description = "Step the end-user is at, as the `step` criterion of this collection takes it. Absent " +
                "when the session completed, failed or was cancelled, when every step is completed, and when " +
                "it cannot be determined.",
        allowableValues = [
            "confirm", "sign_in", "sign_up", "consent", "claims", "claims_validation", "mfa_enrollment",
            "totp_enrollment",
            "passkey_enrollment", "mfa_challenge", "totp_challenge", "passkey_challenge", "reauthentication",
            "link_provider", "password_reset", "password_reset_validation", "password_reset_choice"
        ]
    )
    @get:JsonProperty("current_step")
    val currentStep: String?,
    @get:Schema(
        description = "Client the interactive flow session was started for, which the configuration may no " +
                "longer declare. Absent when an administrator started it, and when the authorization request " +
                "that started it named no valid client."
    )
    @get:JsonProperty("client")
    val client: AdminClientReferenceResource?,
    @get:Schema(
        description = "Whether the end-user signed up during this interactive flow session. While the sign-up " +
                "is in progress, `user` is absent."
    )
    @get:JsonProperty("signed_up")
    val signedUp: Boolean,
    @get:Schema(
        description = "User the interactive flow session identified, with only its identifier claims. Absent " +
                "when the session identified no user, while its sign-up is in progress, and when the user no " +
                "longer exists."
    )
    @get:JsonProperty("user")
    val user: AdminUserResource?,
    @get:Schema(
        description = "Address the latest request of the interactive flow session came from. Absent when no " +
                "request was recorded, which is the case once the session completed."
    )
    @get:JsonProperty("ip")
    val ip: String?,
    @get:Schema(
        description = "User agent the latest request of the interactive flow session sent. Absent when that " +
                "request sent none, and when `ip` is absent."
    )
    @get:JsonProperty("user_agent")
    val userAgent: String?,
    @get:Schema(description = "Date and time at which the interactive flow session started, in UTC.")
    @get:JsonProperty("session_date")
    val sessionDate: LocalDateTime,
    @get:Schema(description = "Date and time at which the interactive flow session expires, in UTC.")
    @get:JsonProperty("expiration_date")
    val expirationDate: LocalDateTime
)
