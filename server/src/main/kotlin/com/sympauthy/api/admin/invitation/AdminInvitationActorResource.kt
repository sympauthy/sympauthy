package com.sympauthy.api.admin.invitation

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.CLIENT_DISPLAY_NAME_PROPERTY_DESCRIPTION
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Who created or revoked an invitation.")
@Serdeable
data class AdminInvitationActorResource(
    @get:Schema(
        description = "What acted: `admin` is an administrator, through this API; `client` a client, through the " +
                "client API; `bootstrap` this server at startup, from the configuration.",
        allowableValues = ["admin", "client", "bootstrap"]
    )
    @get:JsonProperty("kind")
    val kind: String,
    @get:Schema(
        description = "Identifier of what acted, read within `kind`: the identifier of the user who acted as an " +
                "administrator, the identifier of the client, or the key the configuration declares the " +
                "bootstrap invitation under."
    )
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(
        description = CLIENT_DISPLAY_NAME_PROPERTY_DESCRIPTION + " Absent unless `kind` is `client`, and absent " +
                "too when the configuration no longer declares the client.",
        nullable = true
    )
    @get:JsonProperty("display_name")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val displayName: String?,
    @get:Schema(
        description = "User who acted as an administrator, with only its identifier claims. Absent unless `kind` " +
                "is `admin`, on every invitation of a list, and when the user no longer exists."
    )
    @get:JsonProperty("user")
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val user: AdminUserResource?
)
