package com.sympauthy.api.admin.flow

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "One value an interactive flow session holds for its type of flow or for one of its steps, for " +
            "debugging."
)
@Serdeable
data class AdminInteractiveFlowSessionDebugInformationResource(
    @get:Schema(
        description = "Code naming the value, unique within the type or the step it describes. A code is " +
                "never renamed, and a new one may appear in any release. The codes each type answers with are:" +
                "\n\n" +
                "- `oauth2_authorize`: `client_id`, `redirect_uri`, `requested_scopes`, `consented_scopes`, " +
                "`consented_at`, `consented_by`, `granted_scopes`, `granted_at`, `granted_by`, `invitation_id`, " +
                "`state`, `nonce`, `code_challenge`, `code_challenge_method`.\n" +
                "- `mfa_enrollment`, `link_provider`: none.\n\n" +
                "The codes each step answers with are:\n\n" +
                "- `confirm`: `action`, `initiated_by`, `client_id`, `confirmed_at`.\n" +
                "- `sign_in`, `sign_up`: none.\n" +
                "- `consent`: `accepted_scopes`, `accepted_at`.\n" +
                "- `claims`: `missing_claims`.\n" +
                "- `claims_validation`: `validation_media`.\n" +
                "- `mfa_enrollment`: `enrolled_methods`, `mfa_passed_at`, `second_choice_skipped_at`.\n" +
                "- `totp_enrollment`, `passkey_enrollment`: `mfa_passed_at`.\n" +
                "- `mfa_challenge`: `mfa_passed_at`, `challengeable_methods`.\n" +
                "- `totp_challenge`, `passkey_challenge`: `mfa_passed_at`.\n" +
                "- `reauthentication`: `user_id`, `primary_credential_proven_at`.\n" +
                "- `link_provider`: `target_provider_id`, `target_subject`, `authorizing_provider_id`.\n" +
                "- `password_reset`: `code_sent_to_user_id`, `requested_at`.\n" +
                "- `password_reset_validation`: `code_proven_at`.\n" +
                "- `password_reset_choice`: `password_chosen_at`."
    )
    @get:JsonProperty("code")
    val code: String,
    @get:Schema(
        description = "How `value` is written. `text` is a string, `text_list` an array of strings, `date` a " +
                "date and time in UTC, and `presence` a boolean saying whether the interactive flow session " +
                "holds a value this server does not publish.",
        allowableValues = ["text", "text_list", "date", "presence"]
    )
    @get:JsonProperty("type")
    val type: String,
    @get:Schema(
        description = "The value, written as `type` says. Absent when it is not set; the entry is listed all " +
                "the same."
    )
    @get:JsonProperty("value")
    val value: Any?
)

