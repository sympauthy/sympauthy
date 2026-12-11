package com.sympauthy.api.oauth2

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_CLIENT
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_REQUEST
import io.micronaut.http.HttpRequest
import io.micronaut.security.authentication.BasicAuthUtils
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URLDecoder
import java.nio.charset.StandardCharsets.UTF_8

/**
 * Utility class for OAuth2 controllers that require client authentication.
 *
 * It resolves and authenticates the client from the request, supporting two credential transmission methods:
 * - HTTP Basic Auth header (`Authorization: Basic <base64(client_id:client_secret)>`), the identifier and the
 *   secret each form-encoded, RFC 6749 §2.3.1
 * - Form body parameters (`client_id` / `client_secret`)
 *
 * A request sending a secret both ways is refused with `invalid_request`, which RFC 6749 §5.2 names for one that
 * *"utilizes more than one mechanism for authenticating the client"*, before either credential is checked.
 *
 * A secret presented for a configured client that does not match it is recorded as that client failing to
 * authenticate, as `docs/design/audit.md` has it; a request naming no configured client, or sending no secret,
 * names nobody and records nothing.
 *
 * Every other refusal is `invalid_client`, RFC 6749 §5.2. It carries [BASIC_CHALLENGE], and so answers `401`, wherever
 * no public client can be the one refused: on credentials sent in the header, and on every refusal of a client
 * that must be confidential. `docs/design/security.md` says why the rest are answered `400`.
 *
 * This logic lives in a controller-layer utility rather than in a Micronaut
 * [io.micronaut.security.filters.AuthenticationFetcher] because [io.micronaut.security.filters.AuthenticationFetcher]
 * runs before the controller in the security filter chain, at a point where the request body is no longer accessible.
 * For `application/x-www-form-urlencoded` requests, Micronaut's Netty layer decodes the body into form parameters
 * during request processing, which causes [io.micronaut.http.HttpRequest.getBody] to return an empty
 * [java.util.Optional] in the fetcher. Moving the logic here allows Micronaut to bind body parameters correctly
 * via [io.micronaut.http.annotation.Part].
 */
@Singleton
class ClientAuthenticationUtil(
    @Inject private val clientManager: ClientManager,
    @Inject private val auditManager: AuditManager
) {

    /**
     * Resolve and authenticate a client that must be confidential, from the Basic credentials of the
     * `Authorization` header or else from [clientId] and [clientSecret].
     *
     * A public client is refused, since it cannot authenticate. Every refusal carries [BASIC_CHALLENGE].
     */
    suspend fun resolveClient(
        request: HttpRequest<*>,
        clientId: String?,
        clientSecret: String?
    ): Client {
        authenticateWithHeaderOrNull(request, clientSecret)?.let { return it }
        if (clientId == null) {
            throw missingCredentialsException(challenged = true)
        }
        return authenticateOrNull(clientId, clientSecret)
            ?: throw wrongCredentialsException(challenged = true)
    }

    /**
     * Resolve a client that may be public, from the Basic credentials of the `Authorization` header or else
     * from [clientId] and [clientSecret].
     *
     * A confidential client authenticates with its secret, and a public client sends [clientId] alone. A
     * refusal carries [BASIC_CHALLENGE] only where the client sent the header.
     */
    suspend fun resolveClientAllowingPublic(
        request: HttpRequest<*>,
        clientId: String?,
        clientSecret: String?
    ): Client {
        authenticateWithHeaderOrNull(request, clientSecret)?.let { return it }
        if (clientId == null) {
            throw missingCredentialsException(challenged = false)
        }
        val client = if (clientSecret.isNullOrBlank()) {
            clientManager.findPublicClientByIdOrNull(clientId)
        } else {
            authenticateOrNull(clientId, clientSecret)
        }
        return client ?: throw wrongCredentialsException(challenged = false)
    }

    /**
     * The client the `Authorization` header authenticates, or null where it does not use the `Basic` scheme, in
     * which case the body is read instead.
     *
     * A [clientSecret] sent in the body alongside the header is refused with `invalid_request`, and an empty one is
     * no secret, RFC 6749 §3.1. A `client_id` alone is not refused: it identifies the client without authenticating
     * it, RFC 6749 §3.2.1.
     *
     * Credentials that do not decode, or do not authenticate, are refused with [BASIC_CHALLENGE].
     *
     * The scheme is matched regardless of case, and the credentials may follow it after more than one space, as
     * RFC 9110 §11.1 and §11.4 have it. The framework's parser accepts the scheme spelled one way and one space
     * after it, so it is handed the header written that way.
     *
     * The framework's parser undoes the base64 alone. The form encoding RFC 6749 §2.3.1 applies to the identifier
     * and to the secret is undone here, on each half once the parser has split them: a `:` inside either arrives
     * escaped, so the first one left is the separator.
     */
    private suspend fun authenticateWithHeaderOrNull(request: HttpRequest<*>, clientSecret: String?): Client? {
        val authorization = request.headers.authorization
            .orElse(null)
            ?.takeIf { it.startsWith(BASIC_SCHEME_PREFIX, ignoreCase = true) }
            ?: return null
        if (!clientSecret.isNullOrEmpty()) {
            throw multipleMethodsException()
        }
        val credentials = BasicAuthUtils
            .parseCredentials(BASIC_SCHEME_PREFIX + authorization.substring(BASIC_SCHEME_PREFIX.length).trimStart(' '))
            .orElse(null)
            ?: throw wrongCredentialsException(challenged = true)
        val clientId = credentials.username?.let(::formDecodeOrNull)
        val clientSecret = credentials.password?.let(::formDecodeOrNull)
        if (clientId == null || clientSecret == null) {
            throw wrongCredentialsException(challenged = true)
        }
        return authenticateOrNull(clientId, clientSecret)
            ?: throw wrongCredentialsException(challenged = true)
    }

    /**
     * The confidential client [clientId] where [clientSecret] is its secret, or null, recording a failure where
     * [clientId] names a configured client and a secret was sent that is not its.
     */
    private suspend fun authenticateOrNull(clientId: String, clientSecret: String?): Client? {
        val client = clientManager.authenticateClientOrNull(clientId, clientSecret)
        if (client == null && !clientSecret.isNullOrEmpty() && clientManager.findClientByIdOrNull(clientId) != null) {
            auditManager.recordFailedClientAuthentication(clientId)
        }
        return client
    }

    /**
     * [value] with its `application/x-www-form-urlencoded` encoding undone, or null where it holds a `%` that does
     * not begin an escape.
     */
    private fun formDecodeOrNull(value: String): String? = try {
        URLDecoder.decode(value, UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun wrongCredentialsException(challenged: Boolean) = OAuth2Exception(
        errorCode = INVALID_CLIENT,
        detailsId = "authentication.wrong",
        descriptionId = "description.authentication.wrong",
        challenge = if (challenged) BASIC_CHALLENGE else null
    )

    private fun multipleMethodsException() = OAuth2Exception(
        errorCode = INVALID_REQUEST,
        detailsId = "authentication.multiple_methods",
        descriptionId = "description.authentication.multiple_methods"
    )

    private fun missingCredentialsException(challenged: Boolean) = OAuth2Exception(
        errorCode = INVALID_CLIENT,
        detailsId = "authentication.missing_credentials",
        descriptionId = "description.authentication.missing_credentials",
        challenge = if (challenged) BASIC_CHALLENGE else null
    )

    companion object {
        /**
         * The `Basic` scheme and the space separating it from the credentials, as the framework's parser spells
         * them.
         */
        private const val BASIC_SCHEME_PREFIX = "Basic "

        /**
         * The challenge a refused client is answered with: the `Basic` scheme, the only one this server accepts
         * client credentials in, as RFC 6749 §5.2 requires.
         *
         * RFC 7617 §2 requires the realm, and it names the OAuth2 surface, for the reason
         * `docs/design/security.md` gives.
         *
         * Nothing branches on the value: no OAuth2 client reads it, and a browser only keys the credentials it
         * remembers on it and shows it in the prompt it may put up. Renaming it breaks no client.
         */
        const val BASIC_CHALLENGE = """Basic realm="oauth2""""
    }
}
