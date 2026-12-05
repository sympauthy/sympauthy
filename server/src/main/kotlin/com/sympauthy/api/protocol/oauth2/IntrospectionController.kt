package com.sympauthy.api.protocol.oauth2

import com.sympauthy.api.OAUTH2_SURFACE
import com.sympauthy.api.protocol.oauth2.IntrospectionController.Companion.OAUTH2_INTROSPECTION_ENDPOINT
import com.sympauthy.api.protocol.oauth2.resource.IntrospectionResource
import com.sympauthy.api.protocol.oauth2.util.CLIENT_ID_PARAMETER_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.CLIENT_SECRET_PARAMETER_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.ClientAuthenticationUtil
import com.sympauthy.api.protocol.oauth2.util.INVALID_CLIENT_UNAUTHORIZED_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.INVALID_REQUEST_BODY_TOO_LARGE_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.TOKEN_BAD_REQUEST_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.TOKEN_TYPE_HINT_PARAMETER_DESCRIPTION
import com.sympauthy.api.protocol.oauth2.util.getRequiredParam
import com.sympauthy.api.util.RETRY_AFTER_HEADER_DESCRIPTION
import com.sympauthy.api.util.TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION
import com.sympauthy.business.claim.manager.ClaimAclManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.ClaimAclContext
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.publishedMembers
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.token.manager.TokenManager
import com.sympauthy.business.token.model.AuthenticationToken
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.config.model.orThrow
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_FORM_URLENCODED
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Part
import io.micronaut.http.annotation.Post
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule
import io.swagger.v3.oas.annotations.ExternalDocumentation
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject
import java.time.ZoneOffset

@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
@Controller(OAUTH2_INTROSPECTION_ENDPOINT)
class IntrospectionController(
    @Inject private val tokenManager: TokenManager,
    @Inject private val claimAclManager: ClaimAclManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val clientAuthenticationUtil: ClientAuthenticationUtil,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    @Operation(
        description = "Introspect a token, RFC 7662 §2. The client authenticates with HTTP Basic authentication " +
            "or with `client_id` and `client_secret` in the body. A token that does not validate, has expired " +
            "or been revoked, or was issued to another client or for another audience than the one the client " +
            "belongs to is answered as inactive.",
        tags = ["oauth2"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Information about the token, or `active` alone when the token is inactive.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "400", description = TOKEN_BAD_REQUEST_DESCRIPTION),
            ApiResponse(responseCode = "401", description = INVALID_CLIENT_UNAUTHORIZED_DESCRIPTION),
            ApiResponse(responseCode = "413", description = INVALID_REQUEST_BODY_TOO_LARGE_DESCRIPTION)
        ],
        externalDocs = ExternalDocumentation(
            description = "RFC 7662",
            url = "https://datatracker.ietf.org/doc/html/rfc7662"
        )
    )
    @Secured(SecurityRule.IS_ANONYMOUS)
    @Post(consumes = [APPLICATION_FORM_URLENCODED])
    suspend fun introspectToken(
        request: HttpRequest<*>,
        @Part(TOKEN_PARAM)
        @Schema(
            name = TOKEN_PARAM,
            description = "Access token or refresh token to introspect, RFC 7662 §2.1.",
            requiredMode = Schema.RequiredMode.REQUIRED
        )
        token: String?,
        @Part(TOKEN_TYPE_HINT_PARAM)
        @Schema(
            name = TOKEN_TYPE_HINT_PARAM,
            description = TOKEN_TYPE_HINT_PARAMETER_DESCRIPTION,
            allowableValues = ["access_token", "refresh_token"]
        )
        tokenTypeHint: String? = null,
        @Part("client_id")
        @Schema(name = "client_id", description = CLIENT_ID_PARAMETER_DESCRIPTION)
        clientId: String?,
        @Part("client_secret")
        @Schema(name = "client_secret", description = CLIENT_SECRET_PARAMETER_DESCRIPTION)
        clientSecret: String?,
    ): IntrospectionResource {
        val client = clientAuthenticationUtil.resolveClient(request, clientId, clientSecret)
        val requiredToken = getRequiredParam(token, TOKEN_PARAM)

        val authConfig = uncheckedAuthConfig.orThrow()
        val authenticationToken = tokenManager.introspectToken(client, requiredToken, type = null)
            ?: return IntrospectionResource(active = false)

        val grant = authenticationToken.grant
        return IntrospectionResource(
            active = true,
            scope = grant.allScopes.joinToString(" ").ifEmpty { null },
            clientId = grant.clientId,
            tokenType = if (authenticationToken.dpopJkt != null) "DPoP" else "Bearer",
            exp = authenticationToken.expirationDate?.toEpochSecond(ZoneOffset.UTC),
            iat = authenticationToken.issueDate.toEpochSecond(ZoneOffset.UTC),
            authTime = grant.authenticationDate?.toEpochSecond(ZoneOffset.UTC),
            sub = grant.userId?.toString() ?: grant.clientId,
            aud = client.audience.tokenAudience,
            iss = authConfig.issuer,
            jti = authenticationToken.id.toString(),
            additionalClaims = publishedClaimMembers(authenticationToken, client)
        )
    }

    /**
     * The claims of the person the grant of the [authenticationToken] was opened for that this response
     * carries: the ones the [client] it was issued to may read presenting it, and the deployment publishes in
     * the introspection response, as the members they travel as.
     *
     * A member [IntrospectionResource] declares itself is left out rather than written twice, so a claim a
     * deployment named after one of RFC 7662's own members never displaces it.
     *
     * Empty for a grant no person is behind, which is a `client_credentials` grant: there are no claims of
     * anybody to answer.
     */
    private suspend fun publishedClaimMembers(
        authenticationToken: AuthenticationToken,
        client: Client
    ): Map<String, Any> {
        val grant = authenticationToken.grant
        val userId = grant.userId ?: return emptyMap()
        val claims = consentAwareCollectedClaimManager.findByUserIdAndReadableByClientAndPublishedIn(
            userId = userId,
            audienceId = client.audience.id,
            place = ClaimPublicationPlace.INTROSPECTION,
            doors = claimAclManager.getTokenDoors(ClaimAclContext.of(grant, client, authenticationToken.dpopJkt))
        )
        return claims.publishedMembers(reserved = IntrospectionResource.DECLARED_MEMBERS)
    }

    companion object {
        const val OAUTH2_INTROSPECTION_ENDPOINT = "$OAUTH2_SURFACE/introspect"
        const val TOKEN_PARAM = "token"
        const val TOKEN_TYPE_HINT_PARAM = "token_type_hint"
    }
}
