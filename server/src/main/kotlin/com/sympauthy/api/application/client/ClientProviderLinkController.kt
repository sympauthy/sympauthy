package com.sympauthy.api.application.client

import com.sympauthy.api.CLIENT_SURFACE
import com.sympauthy.api.application.client.resource.ClientProviderLinkInputResource
import com.sympauthy.api.application.client.resource.ClientProviderLinkResource
import com.sympauthy.api.application.client.util.CLIENT_TOKEN_UNAUTHORIZED_RESPONSE_DESCRIPTION
import com.sympauthy.api.filter.ObservedRequestFilter.Companion.OBSERVED_REQUEST
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.BODY_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.BODY_TOO_LARGE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.RETURN_URI_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.util.RETURN_URL_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.api.util.orNotFound
import com.sympauthy.business.client.manager.ClientRedirectUriManager
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.AuthorizationFlowManager
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.type.linkprovider.manager.LinkProviderInteractiveFlowTypeManager
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.scope.model.BuiltInClientScopeId
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.token.manager.TokenManager
import com.sympauthy.business.token.model.AuthenticationTokenType.ACCESS
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.security.SecurityRule.CLIENT_USERS_PROVIDERS_WRITE
import com.sympauthy.security.clientAuthentication
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.RequestAttribute
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.inject.Inject

/**
 * Client-API entry point for a client to start linking a third-party identity provider to one of its
 * signed-in end-users, outside of an OAuth2 authorization (e.g. from a "manage sign-in methods" screen).
 *
 * Dual authentication:
 * - the **calling client** authenticates with a client-credentials token holding the `users:providers:write`
 *   scope.
 * - the **end-user** is identified by their access token, passed in the request body and validated to have
 *   been issued to the calling client.
 *
 * It starts an [com.sympauthy.business.flow.model.InteractiveFlowType.LINK_PROVIDER] session for that
 * end-user (gated by a confirmation and — because linking a provider mints a durable login credential — a
 * forced re-authentication) and hands the caller the initial signed `state` + the page URL to drive the
 * browser to. However the link ends, the end-user is redirected back to the client's return URI.
 */
@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Secured(CLIENT_USERS_PROVIDERS_WRITE)
@Controller(ClientProviderLinkController.CLIENT_PROVIDER_LINK_ENDPOINT)
class ClientProviderLinkController(
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val clientRedirectUriManager: ClientRedirectUriManager,
    @Inject private val tokenManager: TokenManager,
    @Inject private val userManager: UserManager,
    @Inject private val providerManager: ProviderManager,
    @Inject private val linkProviderManager: LinkProviderInteractiveFlowTypeManager,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) {

    @Operation(
        description = "Start linking a provider to the user `access_token` was issued for. Send the end-user's " +
            "browser to `redirect_url`: the end-user confirms the link, signs in again, signs in with the " +
            "provider, and is sent back to `return_uri`. " +
            RETURN_URL_DESCRIPTION,
        tags = ["client"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Where to send the end-user's browser to link the provider.",
                useReturnTypeSchema = true
            ),
            ApiResponse(
                responseCode = "400",
                description = "- `client.providers.link.invalid_access_token`: `access_token` is absent, is not an " +
                    "active access token this server issued to this client, was issued for another audience " +
                    "than the one this client belongs to, or was issued for no end-user.\n" +
                    RETURN_URI_BAD_REQUEST_DESCRIPTION + "\n" +
                    BODY_BAD_REQUEST_DESCRIPTION
            ),
            ApiResponse(responseCode = "401", description = CLIENT_TOKEN_UNAUTHORIZED_RESPONSE_DESCRIPTION),
            ApiResponse(
                responseCode = "403",
                description = "- `forbidden`: the access token does not carry the scope `users:providers:write`."
            ),
            ApiResponse(
                responseCode = "404",
                description = "- `not_found`: no provider with this identifier is configured, or its configuration " +
                    "is invalid."
            ),
            ApiResponse(responseCode = "413", description = BODY_TOO_LARGE_RESPONSE_DESCRIPTION)
        ]
    )
    @Post
    @Secured(CLIENT_USERS_PROVIDERS_WRITE)
    @SecurityRequirement(name = "client", scopes = [BuiltInClientScopeId.USERS_PROVIDERS_WRITE])
    suspend fun startLink(
        authentication: Authentication,
        @PathVariable @Parameter(description = "Identifier of the provider to link.") providerId: String,
        @RequestAttribute(OBSERVED_REQUEST) observedRequest: ObservedRequest,
        @Body resource: ClientProviderLinkInputResource
    ): ClientProviderLinkResource {
        val client = authentication.clientAuthentication.client

        // Validate the end-user access token: signature, expiry, grant not revoked, issued to the calling client
        // (enforced by introspectToken), and associated with an end-user (not a client-credentials token).
        val userToken = resource.accessToken
            ?.let { tokenManager.introspectToken(client, it, ACCESS) }
        // A token whose account is gone names no end-user any more, which is the same refusal.
        val user = userToken?.grant?.userId?.let { userManager.findByIdOrNull(it) }
            ?: throw recoverableBusinessExceptionOf(
                "client.providers.link.invalid_access_token",
                "description.client.providers.link.invalid_access_token"
            )

        // Fail fast (before creating any session) on an unknown or disabled provider. Like the unknown-user /
        // unknown-client cases, an absent named resource is a 404 (the provider id is a path variable).
        providerManager.listEnabledProviders().find { it.id == providerId }.orNotFound()

        // Checked against the return URIs the client declared, so the browser is never sent anywhere else.
        val returnUri = clientRedirectUriManager.parseRequestedReturnUri(client, resource.returnUri)

        val flow = authorizationFlowManager.getDefaultInteractiveFlow()
        val session = linkProviderManager.startLinkProviderSession(
            user = user,
            providerId = providerId,
            returnUri = returnUri,
            returnState = clientRedirectUriManager.parseRequestedReturnState(resource.returnState),
            flow = flow,
            initiatingClientId = client.id
        )
        interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observedRequest)

        val (steppedSession, page) = engine.advance(session)
        val redirectUri = pageUriMapper.toRedirectUri(steppedSession, flow, page)
        return ClientProviderLinkResource(
            state = sessionManager.encodeState(steppedSession),
            redirectUrl = redirectUri.toString()
        )
    }

    companion object {
        const val CLIENT_PROVIDER_LINK_ENDPOINT = "$CLIENT_SURFACE/providers/{providerId}/link"
    }
}
