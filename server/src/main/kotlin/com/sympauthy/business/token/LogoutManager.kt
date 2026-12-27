package com.sympauthy.business.token

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.api.exception.oauth2ExceptionOf
import com.sympauthy.api.exception.withRefusalAs
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientRedirectUriManager
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.business.jwt.JwtManager.Companion.PUBLIC_KEY
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_REQUEST
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import io.micronaut.http.uri.UriBuilder
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.util.*

/**
 * Handles an OpenID Connect RP-Initiated Logout 1.0 request: a client sending the person it signed in to this
 * server to sign them out, with the id token it holds. What a logout ends, and why it asks the person nothing, is
 * `docs/design/grants.md`'s.
 */
@Singleton
class LogoutManager(
    @Inject private val jwtManager: JwtManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val clientRedirectUriManager: ClientRedirectUriManager,
    @Inject private val grantManager: GrantManager,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * Revoke the grant [uncheckedIdTokenHint] was issued under, and return the URL the person is sent to:
     * [uncheckedPostLogoutRedirectUri], once it is checked against the client the hint was issued to, carrying
     * [uncheckedState] as `state` where one is sent.
     *
     * Every check is made before the grant is revoked, so a request refused revokes nothing. A grant no longer
     * live, or already collected, leaves nothing to revoke, and the person is sent back all the same.
     *
     * Throws an [OAuth2Exception] carrying [INVALID_REQUEST]:
     * - `logout.id_token_hint.missing` where no hint is sent.
     * - `jwt.malformed` or `jwt.invalid_signature` where the hint is not an id token this server signed. Its
     *   expiry is not read, as RP-Initiated Logout 1.0 §4 advises.
     * - `logout.id_token_hint.invalid_issuer` where its `iss` is not this server.
     * - `logout.id_token_hint.invalid_audience` where its `aud` does not name exactly one client.
     * - `logout.client_id.mismatch` where [uncheckedClientId] is sent and is not that client.
     * - `logout.id_token_hint.unknown_client` where the configuration no longer declares that client.
     * - `logout.id_token_hint.missing_sid` where it names no grant.
     * - one of the refusals of [ClientRedirectUriManager.parseRequestedPostLogoutRedirectUri].
     * - `client.return_state.too_long` where [uncheckedState] is longer than
     *   [ClientRedirectUriManager.RETURN_STATE_MAX_LENGTH] characters, for the reason a `return_state` is.
     * - `client.return_state.invalid_character` where it holds a NUL character, as a `return_state` may not.
     */
    suspend fun revokeGrantByIdTokenHint(
        uncheckedIdTokenHint: String?,
        uncheckedClientId: String?,
        uncheckedPostLogoutRedirectUri: String?,
        uncheckedState: String?
    ): URI {
        val idTokenHint = uncheckedIdTokenHint?.takeIf { it.isNotBlank() }
            ?: throw oauth2ExceptionOf(INVALID_REQUEST, "logout.id_token_hint.missing")
        // Only an id token is signed with this key, so a hint verifying against it is one.
        val decodedHint = withRefusalAs(INVALID_REQUEST) {
            jwtManager.decodeAndVerify(PUBLIC_KEY, idTokenHint, acceptExpired = true)
        }
        if (decodedHint.issuer != uncheckedAuthConfig.orThrow().issuer) {
            throw oauth2ExceptionOf(
                INVALID_REQUEST, "logout.id_token_hint.invalid_issuer",
                "issuer" to decodedHint.issuer.orEmpty()
            )
        }
        val clientId = decodedHint.audience.singleOrNull()
            ?: throw oauth2ExceptionOf(INVALID_REQUEST, "logout.id_token_hint.invalid_audience")
        if (!uncheckedClientId.isNullOrBlank() && uncheckedClientId != clientId) {
            throw oauth2ExceptionOf(INVALID_REQUEST, "logout.client_id.mismatch", "clientId" to uncheckedClientId)
        }
        val client = clientManager.findClientByIdOrNull(clientId)
            ?: throw oauth2ExceptionOf(INVALID_REQUEST, "logout.id_token_hint.unknown_client", "clientId" to clientId)
        val grantId = decodedHint.sessionId?.let(::parseUuidOrNull)
            ?: throw oauth2ExceptionOf(INVALID_REQUEST, "logout.id_token_hint.missing_sid")
        val postLogoutRedirectUri = withRefusalAs(INVALID_REQUEST) {
            clientRedirectUriManager.parseRequestedPostLogoutRedirectUri(client, uncheckedPostLogoutRedirectUri)
        }
        val state = withRefusalAs(INVALID_REQUEST) {
            clientRedirectUriManager.parseRequestedReturnState(uncheckedState)
        }

        grantManager.findByIdOrNull(grantId)?.let {
            grantManager.revokeGrant(it, GrantRevokedBy.LOGOUT, revokedById = null)
        }
        return state?.let { UriBuilder.of(postLogoutRedirectUri).queryParam(STATE_PARAM, it).build() }
            ?: postLogoutRedirectUri
    }

    private fun parseUuidOrNull(value: String): UUID? = try {
        UUID.fromString(value)
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val STATE_PARAM = "state"
    }
}
