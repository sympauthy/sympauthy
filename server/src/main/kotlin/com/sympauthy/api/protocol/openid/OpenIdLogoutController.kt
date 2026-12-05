package com.sympauthy.api.protocol.openid

import com.sympauthy.api.OPENID_SURFACE
import com.sympauthy.api.protocol.oauth2.util.INVALID_REQUEST_BODY_TOO_LARGE_DESCRIPTION
import com.sympauthy.api.protocol.openid.OpenIdLogoutController.Companion.OPENID_LOGOUT_ENDPOINT
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.token.manager.LogoutManager
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpResponse
import io.micronaut.http.MediaType.APPLICATION_FORM_URLENCODED
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Part
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.QueryValue
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule.IS_ANONYMOUS
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Controller(OPENID_LOGOUT_ENDPOINT)
@Secured(IS_ANONYMOUS)
class OpenIdLogoutController(
    @Inject private val logoutManager: LogoutManager
) {

    @Operation(
        description = LOGOUT_DESCRIPTION + " The parameters are sent in the query.",
        tags = ["openid"],
        responses = [
            ApiResponse(responseCode = "303", description = REDIRECT_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "400", description = BAD_REQUEST_RESPONSE_DESCRIPTION)
        ],
        externalDocs = ExternalDocumentation(description = SPECIFICATION_DESCRIPTION, url = SPECIFICATION_URL)
    )
    @Get
    suspend fun logoutWithGet(
        @QueryValue(ID_TOKEN_HINT_PARAM)
        @Parameter(description = ID_TOKEN_HINT_DESCRIPTION)
        idTokenHint: String?,
        @QueryValue(CLIENT_ID_PARAM)
        @Parameter(description = CLIENT_ID_DESCRIPTION)
        clientId: String?,
        @QueryValue(POST_LOGOUT_REDIRECT_URI_PARAM)
        @Parameter(description = POST_LOGOUT_REDIRECT_URI_DESCRIPTION)
        postLogoutRedirectUri: String?,
        @QueryValue(STATE_PARAM)
        @Parameter(description = STATE_DESCRIPTION)
        state: String?,
        @QueryValue(LOGOUT_HINT_PARAM)
        @Parameter(description = LOGOUT_HINT_DESCRIPTION)
        logoutHint: String?,
        @QueryValue(UI_LOCALES_PARAM)
        @Parameter(description = UI_LOCALES_DESCRIPTION)
        uiLocales: String?
    ): HttpResponse<*> = logout(idTokenHint, clientId, postLogoutRedirectUri, state)

    @Operation(
        description = LOGOUT_DESCRIPTION + " The parameters are sent as a form, which keeps the id token out of " +
            "the URL.",
        tags = ["openid"],
        responses = [
            ApiResponse(responseCode = "303", description = REDIRECT_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "400", description = BAD_REQUEST_RESPONSE_DESCRIPTION),
            ApiResponse(responseCode = "413", description = INVALID_REQUEST_BODY_TOO_LARGE_DESCRIPTION)
        ],
        externalDocs = ExternalDocumentation(description = SPECIFICATION_DESCRIPTION, url = SPECIFICATION_URL)
    )
    @Post(consumes = [APPLICATION_FORM_URLENCODED])
    suspend fun logoutWithPost(
        @Part(ID_TOKEN_HINT_PARAM)
        @Schema(name = ID_TOKEN_HINT_PARAM, description = ID_TOKEN_HINT_DESCRIPTION)
        idTokenHint: String?,
        @Part(CLIENT_ID_PARAM)
        @Schema(name = CLIENT_ID_PARAM, description = CLIENT_ID_DESCRIPTION)
        clientId: String?,
        @Part(POST_LOGOUT_REDIRECT_URI_PARAM)
        @Schema(name = POST_LOGOUT_REDIRECT_URI_PARAM, description = POST_LOGOUT_REDIRECT_URI_DESCRIPTION)
        postLogoutRedirectUri: String?,
        @Part(STATE_PARAM)
        @Schema(name = STATE_PARAM, description = STATE_DESCRIPTION)
        state: String?,
        @Part(LOGOUT_HINT_PARAM)
        @Schema(name = LOGOUT_HINT_PARAM, description = LOGOUT_HINT_DESCRIPTION)
        logoutHint: String?,
        @Part(UI_LOCALES_PARAM)
        @Schema(name = UI_LOCALES_PARAM, description = UI_LOCALES_DESCRIPTION)
        uiLocales: String?
    ): HttpResponse<*> = logout(idTokenHint, clientId, postLogoutRedirectUri, state)

    private suspend fun logout(
        idTokenHint: String?,
        clientId: String?,
        postLogoutRedirectUri: String?,
        state: String?
    ): HttpResponse<*> {
        val redirectUri = logoutManager.revokeGrantByIdTokenHint(
            uncheckedIdTokenHint = idTokenHint,
            uncheckedClientId = clientId,
            uncheckedPostLogoutRedirectUri = postLogoutRedirectUri,
            uncheckedState = state
        )
        return HttpResponse.seeOther<Any>(redirectUri)
    }

    companion object {
        const val OPENID_LOGOUT_ENDPOINT = "$OPENID_SURFACE/logout"

        private const val ID_TOKEN_HINT_PARAM = "id_token_hint"
        private const val CLIENT_ID_PARAM = "client_id"
        private const val POST_LOGOUT_REDIRECT_URI_PARAM = "post_logout_redirect_uri"
        private const val STATE_PARAM = "state"
        private const val LOGOUT_HINT_PARAM = "logout_hint"
        private const val UI_LOCALES_PARAM = "ui_locales"

        private const val SPECIFICATION_DESCRIPTION = "OpenID Connect RP-Initiated Logout 1.0, §2"
        private const val SPECIFICATION_URL = "https://openid.net/specs/openid-connect-rpinitiated-1_0.html"

        private const val LOGOUT_DESCRIPTION = "Sign the end-user out of a client, OpenID Connect RP-Initiated " +
            "Logout 1.0 §2: revoke every token issued under the same authorization as the id token sent as " +
            "`id_token_hint`, and send the browser to `post_logout_redirect_uri`. The end-user is not asked to " +
            "confirm."

        private const val ID_TOKEN_HINT_DESCRIPTION = "Id token this server issued to the client, RP-Initiated " +
            "Logout 1.0 §2. An expired one is accepted. When absent, the logout request fails."

        private const val CLIENT_ID_DESCRIPTION = "Identifier of the client, RP-Initiated Logout 1.0 §2. A value " +
            "other than the `aud` of `id_token_hint` fails the logout request. When absent, the client is the " +
            "`aud` of `id_token_hint`."

        private const val POST_LOGOUT_REDIRECT_URI_DESCRIPTION = "URL the browser is sent to once the end-user is " +
            "signed out, RP-Initiated Logout 1.0 §2: one of the `allowed-post-logout-redirect-uris` configured " +
            "for the client, matched exactly except for the port of a `127.0.0.1` or `[::1]` URL. When absent, " +
            "the logout request fails."

        private const val STATE_DESCRIPTION = "Opaque value this server returns unchanged as `state` when it " +
            "sends the browser to `post_logout_redirect_uri`, RP-Initiated Logout 1.0 §2. A value longer than " +
            "512 characters fails the logout request. When absent, the browser is sent without one."

        private const val LOGOUT_HINT_DESCRIPTION = "Hint about the end-user signing out, RP-Initiated Logout 1.0 " +
            "§2. This server reads none: `id_token_hint` names what is signed out."

        private const val UI_LOCALES_DESCRIPTION = "Languages preferred for the UI, RP-Initiated Logout 1.0 §2. " +
            "This server reads none: it shows no page."

        private const val REDIRECT_RESPONSE_DESCRIPTION = "Sends the browser to `post_logout_redirect_uri`, with " +
            "`state` when the logout request carried one. Answered as well when the tokens issued under the same " +
            "authorization as `id_token_hint` were already revoked or expired."

        private const val BAD_REQUEST_RESPONSE_DESCRIPTION = "- `invalid_request`: `id_token_hint` is missing, " +
            "is not an id token this server issued, or was issued to a client the configuration no longer " +
            "declares or before this server named the authorization in its id tokens; `client_id` is not the " +
            "client `id_token_hint` was issued to; or `post_logout_redirect_uri` is missing, malformed or not " +
            "configured for that client; or `state` is longer than 512 characters. Nothing is revoked, and the " +
            "browser is not redirected."
    }
}
