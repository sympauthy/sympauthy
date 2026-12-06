package com.sympauthy.api.admin.invitation

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

internal const val INVITATION_ID_PROPERTY_DESCRIPTION = "Identifier of the invitation."

internal const val INVITATION_AUDIENCE_ID_PROPERTY_DESCRIPTION =
        "Identifier of the audience whose clients accept the invitation."

internal const val INVITATION_TOKEN_PREFIX_PROPERTY_DESCRIPTION =
        "First 8 characters of the invitation's token, to recognize the invitation by."

internal const val INVITATION_STATUS_PROPERTY_DESCRIPTION =
        "Status of the invitation. One still pending at `expires_at` is `expired`."

internal const val INVITATION_CLAIMS_PROPERTY_DESCRIPTION =
        "Claim values applied to the user who consumes the invitation, keyed by claim identifier. Absent when the " +
        "invitation was created without `claims`."

internal const val INVITATION_LOCKED_CLAIMS_PROPERTY_DESCRIPTION =
        "Identifiers of the claims of `claims` the invitation locks: the end-user redeeming it is shown the value " +
        "of each and cannot sign up with another. Absent when it locks none."

internal const val INVITATION_NOTE_PROPERTY_DESCRIPTION =
        "Note left on the invitation for whoever manages it, never shown to the end-user. Absent when it was " +
        "created without one."

internal const val INVITATION_CREATED_AT_PROPERTY_DESCRIPTION =
        "Date and time at which the invitation was created, in UTC."

internal const val INVITATION_EXPIRES_AT_PROPERTY_DESCRIPTION =
        "Date and time at which the invitation expires, in UTC."

internal const val INVITATION_CONSUMED_AT_PROPERTY_DESCRIPTION =
        "Date and time at which the invitation was consumed, in UTC. Absent unless it is `consumed`."

internal const val INVITATION_REVOKED_AT_PROPERTY_DESCRIPTION =
        "Date and time at which the invitation was revoked, in UTC. Absent unless it is `revoked`."

@Schema(description = "An invitation, whoever created it, with everything it records.")
@Serdeable
data class AdminInvitationDetailResource(
    @get:Schema(description = INVITATION_ID_PROPERTY_DESCRIPTION)
    @get:JsonProperty("invitation_id")
    val invitationId: UUID,
    @get:Schema(description = INVITATION_AUDIENCE_ID_PROPERTY_DESCRIPTION)
    @get:JsonProperty("audience_id")
    val audienceId: String,
    @get:Schema(description = INVITATION_TOKEN_PREFIX_PROPERTY_DESCRIPTION)
    @get:JsonProperty("token_prefix")
    val tokenPrefix: String,
    @get:Schema(
        description = INVITATION_STATUS_PROPERTY_DESCRIPTION,
        allowableValues = ["pending", "consumed", "revoked", "expired"]
    )
    @get:JsonProperty("status")
    val status: String,
    @get:Schema(description = INVITATION_CLAIMS_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("claims")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val claims: Map<String, String>?,
    @get:Schema(description = INVITATION_LOCKED_CLAIMS_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("locked_claims")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val lockedClaims: List<String>?,
    @get:Schema(description = INVITATION_NOTE_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("note")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val note: String?,
    @get:Schema(description = "Who created the invitation.")
    @get:JsonProperty("created_by")
    val createdBy: AdminInvitationActorResource,
    @get:Schema(description = INVITATION_CREATED_AT_PROPERTY_DESCRIPTION)
    @get:JsonProperty("created_at")
    val createdAt: LocalDateTime,
    @get:Schema(description = INVITATION_EXPIRES_AT_PROPERTY_DESCRIPTION)
    @get:JsonProperty("expires_at")
    val expiresAt: LocalDateTime,
    @get:Schema(
        description = "User who consumed the invitation, with only its identifier claims. Absent unless it is " +
                "`consumed`, and when the user no longer exists."
    )
    @get:JsonProperty("user")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val user: AdminUserResource?,
    @get:Schema(description = INVITATION_CONSUMED_AT_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("consumed_at")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val consumedAt: LocalDateTime?,
    @get:Schema(description = INVITATION_REVOKED_AT_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("revoked_at")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val revokedAt: LocalDateTime?,
    @get:Schema(
        description = "Who revoked the invitation. `bootstrap` is this server at startup, creating a bootstrap " +
                "invitation for the same audience in its place, and `id` is then the key of that new one. Absent " +
                "unless it is `revoked`."
    )
    @get:JsonProperty("revoked_by")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val revokedBy: AdminInvitationActorResource?,
)
