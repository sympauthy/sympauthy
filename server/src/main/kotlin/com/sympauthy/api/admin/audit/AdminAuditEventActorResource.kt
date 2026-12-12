package com.sympauthy.api.admin.audit

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.util.*

@Schema(
    description = "Who acted in a security event: a user, a client, a user through a client, or this server, " +
            "which holds `server` and nothing else."
)
@Serdeable
data class AdminAuditEventActorResource(
    @get:Schema(
        description = "Identifier of the user who acted: the end-user, or the administrator. Absent when no user " +
                "acted."
    )
    @get:JsonProperty("user_id")
    val userId: UUID?,
    @get:Schema(
        description = "User who acted, as they are now, with only their identifier claims. Absent when no user " +
                "acted, and when the user can no longer be read, `user_id` still naming them."
    )
    @get:JsonProperty("user")
    val user: AdminUserResource?,
    @get:Schema(description = "Client that acted, alone or for the end-user. Absent when no client did.")
    @get:JsonProperty("client")
    val client: AdminClientReferenceResource?,
    @get:Schema(description = "Whether this server itself acted. Absent unless it did, and then `true`.")
    @get:JsonProperty("server")
    val server: Boolean?
)
