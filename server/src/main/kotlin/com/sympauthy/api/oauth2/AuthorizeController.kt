package com.sympauthy.api.oauth2

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.OAUTH2_SURFACE
import com.sympauthy.api.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.exception.databaseRefusalOrNull
import com.sympauthy.api.exception.oauth2ExceptionOf
import com.sympauthy.api.oauth2.AuthorizeController.Companion.OAUTH2_AUTHORIZE_ENDPOINT
import com.sympauthy.business.authorization.ResponseType
import com.sympauthy.business.authorization.UncheckedAuthorizationRequest
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.oauth2.OAuth2ErrorCode.UNSUPPORTED_RESPONSE_TYPE
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.platform.enumValueOfWireNameOrNull
import com.sympauthy.platform.telemetry.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule.IS_ANONYMOUS
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn.QUERY
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject
import kotlinx.coroutines.CancellationException

@Controller(OAUTH2_AUTHORIZE_ENDPOINT)
@Secured(IS_ANONYMOUS)
open class AuthorizeController(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil
) {

    @Operation(
        description = "Start the flow answering an authorization request, OAuth 2.1 §4.1.1. Once the end-user " +
            "completes the flow, the browser is sent to `redirect_uri` with `code`; when the end-user leaves " +
            "it, with `error` set to `access_denied`, or to the error answering why the authorization request " +
            "failed. Either carries `state` when the authorization request did.",
        tags = ["oauth2"],
        parameters = [
            Parameter(
                name = "response_type",
                `in` = QUERY,
                description = "Kind of authorization response the client asks for, OAuth 2.1 §4.1.1. When absent, " +
                    "this server answers `unsupported_response_type`.",
                schema = Schema(
                    type = "string",
                    allowableValues = ["code"]
                )
            ),
            Parameter(
                name = "client_id",
                `in` = QUERY,
                description = "Identifier of the client making the authorization request. When absent, the " +
                    "authorization request fails.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "scope",
                `in` = QUERY,
                description = "Scopes the client asks for, separated by spaces. A scope that is not enabled, " +
                    "is a client scope only the `client_credentials` grant obtains, belongs to another " +
                    "audience or is not allowed to the client fails the authorization request. When absent, " +
                    "the `default-scopes` configured for the client.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "state",
                `in` = QUERY,
                description = "Opaque value this server returns unchanged as `state` when it sends the browser " +
                    "back to `redirect_uri`, OAuth 2.1 §4.1.1. When absent, the browser is sent back without " +
                    "one. A value holding a NUL character fails the authorization request, and is not sent back.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "nonce",
                `in` = QUERY,
                description = "Value this server copies unchanged into the `nonce` claim of the id token issued " +
                    "for the authorization code, OpenID Connect Core 1.0 §3.1.2.1. When absent, the id token " +
                    "carries no `nonce`. A value holding a NUL character fails the authorization request.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "redirect_uri",
                `in` = QUERY,
                description = "URL the browser is sent back to once the flow ends: one of the " +
                    "`allowed-redirect-uris` configured for the client, matched exactly except for the port " +
                    "of a `127.0.0.1` or `[::1]` URL. When absent, the authorization request fails.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "code_challenge",
                `in` = QUERY,
                description = "PKCE code challenge, RFC 7636 §4.3. When absent, or holding a NUL character, the " +
                    "authorization request fails.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "code_challenge_method",
                `in` = QUERY,
                description = "Method that derived `code_challenge` from the code verifier, RFC 7636 §4.3. " +
                    "When absent, `S256`.",
                schema = Schema(
                    type = "string",
                    allowableValues = ["S256"]
                )
            ),
            Parameter(
                name = "max_age",
                `in` = QUERY,
                description = "Maximum number of seconds since the end-user last authenticated, OpenID Connect " +
                    "Core 1.0 §3.1.2.1. The end-user signs in on every authorization request, and the id token " +
                    "states `auth_time`. An OpenID Connect provider the end-user signs in through is sent this " +
                    "`max_age` and asked for `auth_time` as an essential claim, and a sign-in through it whose " +
                    "id token states no `auth_time` this recent is refused; an OAuth 2 provider cannot be used. " +
                    "A value that is not a non-negative integer fails the authorization request. When absent, " +
                    "no maximum.",
                schema = Schema(
                    type = "integer",
                    format = "int64"
                )
            ),
            Parameter(
                name = "invitation_token",
                `in` = QUERY,
                description = "Token of an invitation to bind to the interactive flow session, letting the " +
                    "end-user sign up where the audience of the client takes sign-ups by invitation only. An " +
                    "invitation that is unknown, consumed, revoked, expired or for another audience fails the " +
                    "authorization request, and so does any invitation where the audience of the client does not " +
                    "enable invitations. When absent, no invitation is bound.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "claims",
                `in` = QUERY,
                description = "Claims the client asks for by name in the id token or the userinfo response, as " +
                    "the JSON object OpenID Connect Core 1.0 §5.5 defines. A claim is added only where " +
                    "`claims.<id>.published-in-when-requested` names that response; any other name is ignored, " +
                    "and so are the `essential`, `value` and `values` members. A value that is not such a JSON " +
                    "object fails the authorization request. When absent, the scopes alone decide the claims.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "ui_locales",
                `in` = QUERY,
                description = "Languages the end-user prefers the flow to be shown in, as BCP47 language tags " +
                    "separated by spaces, the most preferred first, OpenID Connect Core 1.0 §3.1.2.1. This server " +
                    "hands the well-formed tags to the UI unchanged and in order, and the UI shows the flow in the " +
                    "first one it translates. A tag that is not well-formed is ignored, and never fails the " +
                    "authorization request. When absent, the UI is handed no language.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "prompt",
                `in` = QUERY,
                description = "Whether the end-user may be shown a page, as values separated by spaces, OpenID " +
                    "Connect Core 1.0 §3.1.2.1. With `none`, this server signs the end-user in on every " +
                    "authorization request, so the browser is sent to `redirect_uri` with `error` set to " +
                    "`login_required`, or to the error answering why the authorization request failed, without " +
                    "showing the end-user a page. Where `client_id` or `redirect_uri` is refused, the browser is " +
                    "sent to the error page of the flow instead, and where `response_type` is, this server answers " +
                    "`400`. `none` beside any other value fails the authorization request. `login` and " +
                    "`select_account` are met by the sign-in or the sign-up every authorization request goes " +
                    "through. An OpenID Connect provider the end-user signs in through is sent `select_account` " +
                    "as it is, and `login` as `max_age=0`, which it is held to as to a `max_age`. " +
                    "With `create`, the end-user is shown the sign-up step rather than the sign-in step, " +
                    "and may go to the sign-in step from there. `create` is ignored, and the end-user shown the " +
                    "sign-in step, where `audiences.<id>.sign-up-enabled` is `false` for the audience of the " +
                    "client and no `invitation_token` is sent, where no provider is enabled and either " +
                    "`auth.by-password.enabled` is `false` or `auth.identifier-claims` is empty, or where the flow " +
                    "of the client configures no URL of its own for the sign-up step. " +
                    "Any other value is ignored, except beside `none`. When absent, the end-user is shown the flow.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "request",
                `in` = QUERY,
                description = "Request object carrying the authorization request as a JWT, OpenID Connect Core 1.0 " +
                    "§6.1. This server does not support request objects, and an authorization request carrying " +
                    "one fails.",
                schema = Schema(
                    type = "string"
                )
            ),
            Parameter(
                name = "request_uri",
                `in` = QUERY,
                description = "URL of a request object carrying the authorization request, OpenID Connect Core " +
                    "1.0 §6.2. This server does not support request objects, and an authorization request " +
                    "carrying one fails.",
                schema = Schema(
                    type = "string"
                )
            )
        ],
        responses = [
            ApiResponse(
                responseCode = "303",
                description = "Sends the browser to the first step of the flow, with `state` identifying the " +
                    "interactive flow session. When the authorization request fails — `client_id` is missing " +
                    "or unknown, the client is not allowed the `authorization_code` grant, or a parameter is " +
                    "refused as its description says — the interactive flow session fails and the browser is " +
                    "sent to the error page of the flow instead of `redirect_uri`. The error page leads to " +
                    "`redirect_uri` only when the end-user leaves it, and never where `client_id` or " +
                    "`redirect_uri` was refused. Where `prompt` holds `none`, the browser is sent to " +
                    "`redirect_uri` with `error`, and `state` unless it was the parameter refused, instead of " +
                    "the error page, unless `client_id` or `redirect_uri` was refused."
            ),
            ApiResponse(
                responseCode = "400",
                description = "- `unsupported_response_type`: `response_type` is missing or is not `code`."
            ),
            ApiResponse(
                responseCode = "503",
                description = "- `temporarily_unavailable`: this server cannot serve the authorization request for " +
                    "now, and `client_id` or `redirect_uri` is missing or refused. When both are valid, the " +
                    "browser is sent to `redirect_uri` with `error` set to `temporarily_unavailable` instead. The " +
                    "`Retry-After` header gives the number of seconds to wait before sending it again.",
                headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
            )
        ],
        externalDocs = ExternalDocumentation(
            description = "OAuth 2.1, §3.1",
            url = "https://datatracker.ietf.org/doc/html/draft-ietf-oauth-v2-1#section-3.1"
        )
    )
    @Get
    suspend fun authorize(
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @QueryValue("response_type")
        responseType: String?,
        @QueryValue("client_id")
        uncheckedClientId: String?,
        @QueryValue("redirect_uri")
        uncheckedRedirectUri: String?,
        @QueryValue("scope")
        uncheckedScopes: String?,
        @QueryValue("state")
        uncheckedClientState: String?,
        @QueryValue("nonce")
        uncheckedClientNonce: String?,
        @QueryValue("code_challenge")
        uncheckedCodeChallenge: String?,
        @QueryValue("code_challenge_method")
        uncheckedCodeChallengeMethod: String?,
        @QueryValue("invitation_token")
        uncheckedInvitationToken: String?,
        @QueryValue("max_age")
        uncheckedMaxAge: String?,
        @QueryValue("claims")
        uncheckedClaims: String?,
        @QueryValue("ui_locales")
        uncheckedUiLocales: String? = null,
        @QueryValue("prompt")
        uncheckedPrompt: String? = null,
        @QueryValue("request")
        uncheckedRequest: String? = null,
        @QueryValue("request_uri")
        uncheckedRequestUri: String? = null
    ): HttpResponse<*> {
        if (responseType.isNullOrBlank()) {
            throw oauth2ExceptionOf(UNSUPPORTED_RESPONSE_TYPE, "authorize.response_type.missing")
        }
        return when (enumValueOfWireNameOrNull<ResponseType>(responseType)) {
            ResponseType.CODE -> authorizeWithCodeFlow(
                observedRequest = observedRequest,
                authorizationRequest = UncheckedAuthorizationRequest(
                    clientId = uncheckedClientId,
                    redirectUri = uncheckedRedirectUri,
                    scopes = uncheckedScopes,
                    state = uncheckedClientState,
                    nonce = uncheckedClientNonce,
                    codeChallenge = uncheckedCodeChallenge,
                    codeChallengeMethod = uncheckedCodeChallengeMethod,
                    invitationToken = uncheckedInvitationToken,
                    maxAge = uncheckedMaxAge,
                    claims = uncheckedClaims,
                    uiLocales = uncheckedUiLocales,
                    prompt = uncheckedPrompt,
                    requestObject = uncheckedRequest,
                    requestObjectUri = uncheckedRequestUri
                )
            )

            null -> throw oauth2ExceptionOf(
                UNSUPPORTED_RESPONSE_TYPE, "authorize.response_type.invalid",
                "responseType" to responseType
            )
        }
    }

    /**
     * Start the flow answering [authorizationRequest] and send the browser to its first page — the sign-up page in
     * place of the sign-in page where the request opens on it — or, where it was refused and forbids any page, back to
     * the client's `redirect_uri` with the refusal. Where the database's circuit breaker cut it before its session
     * was written, send the browser back to the client with `temporarily_unavailable`: a `503` would reach the
     * end-user rather than the client. An authorization request whose client or `redirect_uri` is not validated
     * cannot be sent back, and is answered the `503`, and so is one cut once its session was written.
     */
    private suspend fun authorizeWithCodeFlow(
        observedRequest: ObservedRequest,
        authorizationRequest: UncheckedAuthorizationRequest
    ): HttpResponse<*> {
        val started = try {
            authorizationManager.startAuthorizationWith(authorizationRequest)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure.databaseRefusalOrNull() == null) throw failure
            authorizationManager.recordTemporarilyUnavailable(authorizationRequest)
            val redirectUri = authorizationManager.getTemporarilyUnavailableRedirectUriOrNull(authorizationRequest)
                ?: throw failure
            return HttpResponse.seeOther<Any>(redirectUri)
        }
        val (session, flow) = started
        interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observedRequest)

        val (steppedSession, page) = engine.advance(session)
        // A request forbidding any page is not shown the error page either: its refusal goes straight to the
        // client, as leaving the failed session would send it, wherever the client's redirect URI was validated.
        if (page == InteractiveFlowStepPage.Error && started.silent) {
            pageUriMapper.getLeaveUriOrNull(steppedSession)?.let { return HttpResponse.seeOther<Any>(it) }
        }
        val redirectUri = pageUriMapper.toRedirectUri(
            session = steppedSession,
            flow = flow,
            page = started.pageToOpenOn(page)
        )
        return HttpResponse.seeOther<Any>(redirectUri)
    }

    companion object {
        const val OAUTH2_AUTHORIZE_ENDPOINT = "$OAUTH2_SURFACE/authorize"
    }
}
