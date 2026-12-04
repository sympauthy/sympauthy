package com.sympauthy.api.operator.admin.resource

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(
    description = "A user, with the values it holds for some of the claims."
)
@Serdeable
data class AdminUserResource(
    @get:Schema(
        description = "Identifier of the user."
    )
    @get:JsonProperty("user_id")
    val userId: UUID,
    @get:Schema(
        description = "Status of the user.",
        allowableValues = ["enabled", "disabled"]
    )
    val status: String,
    @get:Schema(
        description = "Date and time at which the user was created, in UTC."
    )
    @get:JsonProperty("created_at")
    val createdAt: LocalDateTime,
    @get:Schema(
        description = "$USER_LAST_AUTHENTICATED_AT_PROPERTY_DESCRIPTION, or when the user is embedded in a grant, " +
                "an interactive flow session or an invitation."
    )
    @get:JsonProperty("last_authenticated_at")
    val lastAuthenticatedAt: LocalDateTime?,
    @get:Schema(
        description = "$USER_LAST_REFRESHED_AT_PROPERTY_DESCRIPTION, or when the user is embedded in a grant, " +
                "an interactive flow session or an invitation."
    )
    @get:JsonProperty("last_refreshed_at")
    val lastRefreshedAt: LocalDateTime?,
    @get:Schema(
        description = "Values the user holds, keyed by claim identifier. In the user collection, the " +
                "claims the `claims` parameter selected, a selected claim the user holds no value for " +
                "being null. In a grant, an interactive flow session and an " +
                "invitation, the identifier claims the user holds a value for. Null when `claims` is sent empty.",
        nullable = true
    )
    @get:JsonInclude(JsonInclude.Include.ALWAYS)
    val claims: Map<String, Any?>? = null
)
