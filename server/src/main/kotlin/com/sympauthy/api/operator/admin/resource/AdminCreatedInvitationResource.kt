package com.sympauthy.api.operator.admin.resource

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(description = "An invitation just created, with its token.")
@Serdeable
data class AdminCreatedInvitationResource(
    @get:Schema(description = "Identifier of the invitation.")
    @get:JsonProperty("invitation_id")
    val invitationId: UUID,
    @get:Schema(
        description = "Token of the invitation, sent as `invitation_token` on the authorization request of " +
                "the end-user it invites. No other response carries it."
    )
    val token: String,
    @get:Schema(description = "Identifier of the audience whose clients accept the invitation.")
    @get:JsonProperty("audience_id")
    val audienceId: String,
    @get:Schema(
        description = "Status of the invitation. It is `expired` only where `expires_at` was asked for in " +
                "the past.",
        allowableValues = ["pending", "expired"]
    )
    val status: String,
    @get:Schema(
        description = "Claim values applied to the user who consumes the invitation, keyed by claim " +
                "identifier. Absent when the invitation was created without `claims`.",
        nullable = true
    )
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val claims: Map<String, String>?,
    @get:Schema(
        description = "Identifiers of the claims of `claims` the invitation locks: the end-user redeeming it is " +
                "shown the value of each and cannot sign up with another. Absent when it locks none.",
        nullable = true
    )
    @get:JsonProperty("locked_claims")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val lockedClaims: List<String>?,
    @get:Schema(
        description = "Note left on the invitation for whoever manages it, never shown to the end-user. " +
                "Absent when it was created without one.",
        nullable = true
    )
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val note: String?,
    @get:Schema(description = "Date and time at which the invitation was created, in UTC.")
    @get:JsonProperty("created_at")
    val createdAt: LocalDateTime,
    @get:Schema(description = "Date and time at which the invitation expires, in UTC.")
    @get:JsonProperty("expires_at")
    val expiresAt: LocalDateTime,
)
