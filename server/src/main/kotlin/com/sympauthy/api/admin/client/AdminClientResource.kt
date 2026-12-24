package com.sympauthy.api.admin.client

import com.fasterxml.jackson.annotation.JsonProperty
import com.sympauthy.api.admin.receiver.AdminReceiverResource
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "A client the configuration declares, without its secret."
)
@Serdeable
data class AdminClientResource(
    @get:Schema(description = "Identifier of the client.")
    @get:JsonProperty("client_id")
    val clientId: String,
    @get:Schema(description = CLIENT_DISPLAY_NAME_PROPERTY_DESCRIPTION)
    @get:JsonProperty("display_name")
    val displayName: String?,
    @get:Schema(
        description = "Type of the client. A `public` client holds no secret and must use PKCE.",
        allowableValues = ["public", "confidential"]
    )
    val type: String,
    @get:Schema(
        description = "Whose consent the client acts under. A `first_party` client is one of its audience's own " +
                "applications, and shares the consent its audience's first-party clients hold; a `third_party` " +
                "client is an outside party, consented to on its own and always asked.",
        allowableValues = ["first_party", "third_party"]
    )
    val kind: String,
    @get:Schema(description = "Identifier of the audience the client belongs to.")
    @get:JsonProperty("audience_id")
    val audienceId: String,
    @get:ArraySchema(
        arraySchema = Schema(
            description = "Grant types the client may use."
        ),
        schema = Schema(
            allowableValues = [
                "authorization_code",
                "refresh_token",
                "client_credentials",
                "urn:ietf:params:oauth:grant-type:token-exchange"
            ]
        )
    )
    @get:JsonProperty("allowed_grant_types")
    val allowedGrantTypes: List<String>,
    @get:Schema(
        description = "Identifier of the flow an end-user goes through to authorize the client. Absent when " +
                "the configuration names none for the client, and the default flow is used."
    )
    @get:JsonProperty("authorization_flow_id")
    val authorizationFlowId: String?,
    @get:Schema(
        description = "Scopes the client may request. Absent when the configuration does not restrict them, " +
                "and the client may request every scope."
    )
    @get:JsonProperty("allowed_scopes")
    val allowedScopes: List<String>?,
    @get:Schema(
        description = "Scopes the client is given when its authorization request names none."
    )
    @get:JsonProperty("default_scopes")
    val defaultScopes: List<String>,
    @get:Schema(
        description = "URLs the client may send the end-user back to after authorization. Empty when the " +
                "client may not use the `authorization_code` grant."
    )
    @get:JsonProperty("allowed_redirect_uris")
    val allowedRedirectUris: List<String>,
    @get:Schema(
        description = "URL a flow the client starts for an end-user, such as an MFA enrollment, sends the " +
                "end-user back to when the request starting it names no `return_uri`. Absent when the " +
                "configuration gives the client none."
    )
    @get:JsonProperty("return_uri")
    val returnUri: String?,
    @get:Schema(
        description = "URLs, besides `return_uri`, a request starting such a flow may name as its `return_uri`."
    )
    @get:JsonProperty("allowed_return_uris")
    val allowedReturnUris: List<String>,
    @get:Schema(
        description = "URLs a logout request may name as its `post_logout_redirect_uri`. A client configured " +
                "with none cannot sign an end-user out through the logout endpoint."
    )
    @get:JsonProperty("allowed_post_logout_redirect_uris")
    val allowedPostLogoutRedirectUris: List<String>,
    @get:Schema(
        description = "Receivers this server sends the client's callbacks to, written on the client or inherited " +
                "from its template. The receiver receiving `authorization` is called during an authorization to " +
                "decide which scopes to grant, before the scope granting rules."
    )
    @get:JsonProperty("receivers")
    val receivers: List<AdminReceiverResource>,
    @get:Schema(
        description = "What this server does when the `authorization` callback fails, for example on a timeout " +
                "or an error response. `deny_all` denies every requested scope; `fallback_to_rules` applies the " +
                "scope granting rules instead. Absent unless one of `receivers` receives `authorization`.",
        allowableValues = ["deny_all", "fallback_to_rules"]
    )
    @get:JsonProperty("on_failure")
    val onFailure: String?
)
