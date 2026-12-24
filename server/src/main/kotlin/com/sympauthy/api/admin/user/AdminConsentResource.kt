package com.sympauthy.api.admin.user

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(
    description = "A consent: the scopes an end-user consented to, either for an audience, which its first-party " +
        "clients share, or for one third-party client of the audience, which is its alone."
)
@Serdeable
data class AdminConsentResource(
    @get:Schema(description = "Identifier of the consent.")
    @get:JsonProperty("consent_id")
    val consentId: UUID,
    @get:Schema(description = "Identifier of the user the consent belongs to.")
    @get:JsonProperty("user_id")
    val userId: UUID,
    @get:Schema(
        description = "Third-party client the consent was given to, which the configuration may no longer " +
                "declare. Absent for the consent an audience's first-party clients share."
    )
    val client: AdminClientReferenceResource? = null,
    @get:Schema(description = "Identifier of the audience the consent was given in.")
    @get:JsonProperty("audience_id")
    val audienceId: String,
    @get:Schema(
        description = "Client whose authorization request last updated the consent, which the configuration may " +
                "no longer declare."
    )
    @get:JsonProperty("prompted_by_client")
    val promptedByClient: AdminClientReferenceResource,
    @get:Schema(description = "Scopes the end-user consented to.")
    val scopes: List<String>,
    @get:Schema(
        description = "Scopes among `scopes` the end-user accepted on the consent page. The others were " +
                "consented automatically, and the end-user is asked for them where the consent page is shown."
    )
    @get:JsonProperty("user_consented_scopes")
    val userConsentedScopes: List<String>,
    @get:Schema(
        description = "Date and time at which the end-user first gave the consent, in UTC. It never moves while " +
                "the consent is active."
    )
    @get:JsonProperty("consented_at")
    val consentedAt: LocalDateTime,
    @get:Schema(
        description = "Date and time at which an authorization last added a scope to the consent, or the " +
                "end-user accepted one held automatically, in UTC."
    )
    @get:JsonProperty("updated_at")
    val updatedAt: LocalDateTime,
    @get:Schema(
        description = "Date and time at which the consent was revoked, in UTC. Null when the consent is " +
                "active.",
        nullable = true
    )
    @get:JsonProperty("revoked_at")
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val revokedAt: LocalDateTime?,
    @get:Schema(
        description = "Who revoked the consent. Null when the consent is active.",
        nullable = true,
        allowableValues = ["user", "admin"]
    )
    @get:JsonProperty("revoked_by")
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val revokedBy: String?,
    @get:Schema(
        description = "Identifier of the user who revoked the consent. Null when the consent is active.",
        nullable = true
    )
    @get:JsonProperty("revoked_by_id")
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val revokedById: UUID?
)
