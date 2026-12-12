package com.sympauthy.api.admin.audit

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.CLIENT_DISPLAY_NAME_PROPERTY_DESCRIPTION
import com.sympauthy.api.admin.user.AdminUserResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "What a security event is about.")
@Serdeable
data class AdminAuditEventAboutResource(
    @get:Schema(
        description = "What the event is about: `user` an account; `client` a client that failed to " +
                "authenticate; `invitation` an invitation.",
        allowableValues = ["user", "client", "invitation"]
    )
    @get:JsonProperty("kind")
    val kind: String,
    @get:Schema(
        description = "Identifier of what the event is about, read within `kind`: the identifier of the user, " +
                "the identifier of the client, or the identifier of the invitation."
    )
    @get:JsonProperty("id")
    val id: String,
    @get:Schema(
        description = CLIENT_DISPLAY_NAME_PROPERTY_DESCRIPTION + " Absent unless `kind` is `client`, and absent " +
                "too when the configuration no longer declares the client."
    )
    @get:JsonProperty("display_name")
    val displayName: String?,
    @get:Schema(
        description = "User the event is about, as they are now, with only their identifier claims. Absent " +
                "unless `kind` is `user`, and when the user no longer exists."
    )
    @get:JsonProperty("user")
    val user: AdminUserResource?
)
