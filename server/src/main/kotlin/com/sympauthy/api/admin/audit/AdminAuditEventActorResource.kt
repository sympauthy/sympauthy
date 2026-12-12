package com.sympauthy.api.admin.audit

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Who acted in a security event: a user, a client, a user through a client, or this server, " +
            "which holds `server` and nothing else."
)
@Serdeable
data class AdminAuditEventActorResource(
    @get:Schema(
        description = "User who acted, as they are now, with only their identifier claims: the end-user, or the " +
                "administrator. Absent where no user acted, and when the user no longer exists."
    )
    @get:JsonProperty("user")
    val user: AdminUserResource?,
    @get:Schema(description = "Client that acted, alone or for the end-user. Absent where no client did.")
    @get:JsonProperty("client")
    val client: AdminClientReferenceResource?,
    @get:Schema(description = "`true` where this server itself acted. Absent otherwise.")
    @get:JsonProperty("server")
    val server: Boolean?
)
