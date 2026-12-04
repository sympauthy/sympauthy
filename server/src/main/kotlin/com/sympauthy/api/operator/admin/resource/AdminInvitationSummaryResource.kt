package com.sympauthy.api.operator.admin.resource

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(description = "An invitation, as the collection lists it, whoever created it.")
@Serdeable
data class AdminInvitationSummaryResource(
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
        description = "Identifier of the user who consumed the invitation. Absent unless it is `consumed`.",
        nullable = true
    )
    @get:JsonProperty("user_id")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val userId: UUID?,
    @get:Schema(description = INVITATION_CONSUMED_AT_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("consumed_at")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val consumedAt: LocalDateTime?,
    @get:Schema(description = INVITATION_REVOKED_AT_PROPERTY_DESCRIPTION, nullable = true)
    @get:JsonProperty("revoked_at")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val revokedAt: LocalDateTime?,
)
