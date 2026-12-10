package com.sympauthy.api.openid.discovery

import com.sympauthy.api.oauth2.AuthorizeController.Companion.OAUTH2_AUTHORIZE_ENDPOINT
import com.sympauthy.api.oauth2.IntrospectionController.Companion.OAUTH2_INTROSPECTION_ENDPOINT
import com.sympauthy.api.oauth2.RevokeController.Companion.OAUTH2_REVOKE_ENDPOINT
import com.sympauthy.api.oauth2.TokenController.Companion.OAUTH2_TOKEN_ENDPOINT
import com.sympauthy.api.openid.OpenIdLogoutController.Companion.OPENID_LOGOUT_ENDPOINT
import com.sympauthy.api.openid.OpenIdUserInfoController.Companion.OPENID_USERINFO_ENDPOINT
import com.sympauthy.api.openid.discovery.PublicKeySetController.Companion.OPENID_JWKS_ENDPOINT
import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.Prompt
import com.sympauthy.business.authorization.ResponseType
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.scope.ScopePublicationPlace
import com.sympauthy.business.token.DpopManager
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getUri
import com.sympauthy.config.urls.orThrow
import com.sympauthy.platform.wireName
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule.IS_ANONYMOUS
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

/**
 * Serve the discovery document: what a client that has not been told what to ask for can find out
 * about this deployment.
 *
 * Every capability here is read from the set that serves it, so that changing what the server does
 * changes what it advertises. `response_types_supported` and `grant_types_supported` are
 * [ResponseType] and [GrantType], the closed sets the authorization and token endpoints branch on
 * exhaustively: a value added to either does not compile until its endpoint implements it.
 * `prompt_values_supported` is [Prompt], the values the authorization endpoint serves rather than
 * ignores. The document is the contract a conforming client configures itself from, so a capability
 * listed and not served puts the failure on a correct client doing what it was told, and one served
 * and not listed cannot be found by a client that reads capabilities rather than documentation.
 *
 * Leaving a member out is not saying no. OpenID Connect Discovery 1.0 §3 and RFC 8414 §2 give some
 * members a value an absent one takes, and a client reads that value exactly as if it had been
 * written: `request_uri_parameter_supported` is then true, `response_modes_supported` is `query` and
 * `fragment`, and the token and revocation endpoints accept `client_secret_basic` alone. So every
 * member with a default is written out, whether or not its default happens to be true of this server,
 * and [OpenIdConfigurationResource] declares each of them non-null so that none can be left out.
 *
 * The client authentication methods, the response mode and the subject type are written out because
 * nothing dispatches on a closed set of any of them —
 * [com.sympauthy.api.oauth2.ClientAuthenticationUtil] tries the header and then the
 * body rather than branching on a named method, and the authorization response is always written into
 * the query string of `redirect_uri`. An enum whose one reader is this document would relocate those
 * literals rather than derive them, so they are held by their test instead.
 *
 * `scopes_supported` and `claims_supported` are the exception to all of it, and deliberately: each says
 * what a client could ask for, and each names what the deployment wrote `published-in: [ discovery ]`
 * against rather than what this server happens to serve. Both are served whether or not they appear
 * here — see `docs/design/claims.md` and `docs/design/security.md`.
 */
@Secured(IS_ANONYMOUS)
@Controller("/.well-known/openid-configuration")
class OpenIdConfigurationController(
    @Inject private val scopeManager: ScopeManager,
    @Inject private val claimManager: ClaimManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig
) {

    @Operation(
        description = "Retrieve the metadata a client configures itself from, OpenID Connect Discovery 1.0 §4.",
        tags = ["openiddiscovery"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Metadata of this server.",
                useReturnTypeSchema = true
            )
        ]
    )
    @Get
    suspend fun getConfiguration(): OpenIdConfigurationResource {
        val authConfig = uncheckedAuthConfig.orThrow()
        val urlsConfig = uncheckedUrlsConfig.orThrow()
        val advancedConfig = uncheckedAdvancedConfig.orThrow()

        val scopes = scopeManager.listEnabledScopes()
            .filter { it.isPublishedIn(ScopePublicationPlace.DISCOVERY) }
            .map { it.scope }
        // A claim is named here because its file said `discovery` and for no other reason, and a claim
        // saying that is held to naming a place that carries the value too: see docs/design/claims.md.
        val claims = claimManager.listEnabledClaims()
            .filter { it.isPublishedIn(ClaimPublicationPlace.DISCOVERY) }
            .flatMap { listOfNotNull(it.id, it.verifiedId) }

        return OpenIdConfigurationResource(
            issuer = authConfig.issuer,
            authorizationEndpoint = urlsConfig.getUri(OAUTH2_AUTHORIZE_ENDPOINT).toString(),
            tokenEndpoint = urlsConfig.getUri(OAUTH2_TOKEN_ENDPOINT).toString(),
            userInfoEndpoint = urlsConfig.getUri(OPENID_USERINFO_ENDPOINT).toString(),
            jwksUri = urlsConfig.getUri(OPENID_JWKS_ENDPOINT).toString(),
            revocationEndpoint = urlsConfig.getUri(OAUTH2_REVOKE_ENDPOINT).toString(),
            revocationEndpointAuthMethodsSupported = listOf("client_secret_basic", "client_secret_post", "none"),
            introspectionEndpoint = urlsConfig.getUri(OAUTH2_INTROSPECTION_ENDPOINT).toString(),
            introspectionEndpointAuthMethodsSupported = listOf("client_secret_basic", "client_secret_post"),
            endSessionEndpoint = urlsConfig.getUri(OPENID_LOGOUT_ENDPOINT).toString(),
            frontchannelLogoutSupported = false,
            backchannelLogoutSupported = true,
            backchannelLogoutSessionSupported = true,
            scopesSupported = scopes,
            responseTypesSupported = ResponseType.entries.map { it.wireName },
            responseModesSupported = listOf("query"),
            grantTypesSupported = GrantType.entries.map { it.wireName },
            subjectTypesSupported = listOf("public"),
            // Only the algorithm id tokens are signed with, without the RS256 OpenID Connect Discovery 1.0 §3
            // asks for: see docs/design/security.md.
            idTokenSigningAlgValuesSupported = listOf(advancedConfig.publicJwtAlgorithm.name),
            tokenEndpointAuthMethodsSupported = listOf("client_secret_basic", "client_secret_post", "none"),
            claimTypesSupported = listOf("normal"),
            claimsSupported = claims,
            // Served on every authorization and refused on none, whatever any claim's file says: a
            // deployment that opened no channel to a request answers one by changing nothing, which is what
            // the parameter asks for when it names a claim nobody opened. See docs/design/claims.md.
            claimsParameterSupported = true,
            requestParameterSupported = false,
            requestUriParameterSupported = false,
            requireRequestUriRegistration = false,
            codeChallengeMethodsSupported = CodeChallengeMethod.entries.map { it.value },
            promptValuesSupported = Prompt.entries.map { it.wireName },
            dpopSigningAlgValuesSupported = DpopManager.SUPPORTED_ALGORITHMS.toList()
        )
    }
}
