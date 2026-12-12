package com.sympauthy.api.admin.audit

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime
import java.util.*

@Schema(
    description = "A security event the record holds, summarized: what happened, how it ended, what it is about " +
            "and who acted. Every code it carries is OCSF's."
)
@Serdeable
data class AdminAuditEventResource(
    @get:Schema(
        description = "Identifier of the event, which the event the SIEM received carries as `metadata.uid`."
    )
    @get:JsonProperty("id")
    val id: UUID,
    @get:Schema(description = "Date and time at which the event was written, in UTC.")
    @get:JsonProperty("time")
    val time: LocalDateTime,
    @get:Schema(
        description = "OCSF class and activity of the event, each in lower case with its words joined by " +
                "underscores.",
        allowableValues = [
            "authentication.logon",
            "authentication.logoff",
            "authentication.account_switch",
            "user_management.create",
            "user_management.update",
            "user_management.password_reset",
            "user_management.enable_mfa_factors",
            "user_management.disable_mfa_factors",
            "user_management.assign_privileges",
            "user_management.remove_privileges",
            "entity_management.create",
            "entity_management.deactivate"
        ]
    )
    @get:JsonProperty("type")
    val type: String,
    @get:Schema(description = "OCSF status of the event, in lower case.", allowableValues = ["success", "failure"])
    @get:JsonProperty("status")
    val status: String,
    @get:Schema(
        description = "OCSF `status_detail` of a failure: `INVALID_CREDENTIALS` for a wrong password, second " +
                "factor, reset code or client secret, `ACCOUNT_DISABLED` for an account that is not enabled. " +
                "Absent when the event succeeded, or failed for a reason the record gives no detail of.",
        allowableValues = ["INVALID_CREDENTIALS", "ACCOUNT_DISABLED"]
    )
    @get:JsonProperty("reason")
    val reason: String?,
    @get:Schema(description = "What the event is about.")
    @get:JsonProperty("about")
    val about: AdminAuditEventAboutResource,
    @get:Schema(
        description = "Who acted. Absent when the event failed: nobody has been proven to be anybody then."
    )
    @get:JsonProperty("actor")
    val actor: AdminAuditEventActorResource?,
    @get:Schema(
        description = "Client an authentication event concerns. Absent when the event concerns none."
    )
    @get:JsonProperty("client")
    val client: AdminClientReferenceResource?,
    @get:Schema(
        description = "Address the request behind the event came from. Absent when no request lay behind it."
    )
    @get:JsonProperty("address")
    val address: String?
)
