package com.sympauthy.business.client

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.platform.isStorableText
import io.micronaut.http.HttpStatus.BAD_REQUEST
import jakarta.inject.Singleton
import java.net.URI
import java.net.URISyntaxException

/**
 * Validates the URLs a request asks to send a person back to against what a [Client] declared: the OAuth2
 * `redirect_uri` of an authorization against its redirect URIs, the `return_uri` of a flow a client or an
 * administrator started against its return URIs, and the `post_logout_redirect_uri` of a logout against its
 * post-logout redirect URIs.
 *
 * No list is ever read for another, as `docs/design/security.md` has it.
 */
@Singleton
class ClientRedirectUriManager {

    /**
     * Parses [uncheckedRedirectUri] and checks it against [client]'s registered redirect URIs, returning
     * the validated [URI]. One that is missing, malformed or not registered throws a [BusinessException]
     * whose detail id says which of the three it was.
     *
     * The exception is not recoverable: the authorization the redirect URI arrived with fails, so the end-user
     * reaches the flow's error page rather than an unusable redirect URI.
     */
    fun parseRequestedRedirectUri(
        client: Client,
        uncheckedRedirectUri: String?
    ): URI {
        if (uncheckedRedirectUri.isNullOrBlank()) {
            throw BusinessException(
                recoverable = false,
                detailsId = "client.redirect_uri.missing",
                descriptionId = "description.client.redirect_uri.missing"
            )
        }
        return parseAllowedUri(
            uncheckedUri = uncheckedRedirectUri,
            allowedUris = client.allowedRedirectUris,
            valueName = "redirect_uri",
            invalid = { values, e ->
                BusinessException(
                    recoverable = false,
                    detailsId = "client.redirect_uri.invalid",
                    descriptionId = "description.client.redirect_uri.invalid",
                    values = values,
                    throwable = e
                )
            },
            notAllowed = { values ->
                BusinessException(
                    recoverable = false,
                    detailsId = "client.redirect_uri.not_allowed",
                    descriptionId = "description.client.redirect_uri.not_allowed",
                    values = values
                )
            }
        )
    }

    /**
     * Parses [uncheckedReturnUri] and checks it against [client]'s return URIs, returning the validated [URI]:
     * [Client.returnUri] where [uncheckedReturnUri] is null or blank, and otherwise [uncheckedReturnUri] where
     * it is [Client.returnUri] or one of [Client.allowedReturnUris], compared as a redirect URI is.
     *
     * Throws a recoverable [BusinessException], since the URL is the request's own to correct:
     * - `client.return_uri.missing` where the request names none and the client declares no return URI.
     * - `client.return_uri.invalid` where the URL cannot be parsed.
     * - `client.return_uri.not_allowed` where the client declares neither as this URL.
     */
    fun parseRequestedReturnUri(
        client: Client,
        uncheckedReturnUri: String?
    ): URI {
        val returnUri = uncheckedReturnUri?.takeIf { it.isNotBlank() }
            ?: client.returnUri
            ?: throw recoverableBusinessExceptionOf(
                "client.return_uri.missing",
                "description.client.return_uri.missing",
                "clientId" to client.id
            )
        return parseAllowedUri(
            uncheckedUri = returnUri,
            allowedUris = listOfNotNull(client.returnUri) + client.allowedReturnUris,
            valueName = "return_uri",
            invalid = { values, e ->
                BusinessException(
                    recoverable = true,
                    detailsId = "client.return_uri.invalid",
                    descriptionId = "description.client.return_uri.invalid",
                    recommendedStatus = BAD_REQUEST,
                    values = values,
                    throwable = e
                )
            },
            notAllowed = { values ->
                BusinessException(
                    recoverable = true,
                    detailsId = "client.return_uri.not_allowed",
                    descriptionId = "description.client.return_uri.not_allowed",
                    recommendedStatus = BAD_REQUEST,
                    values = values
                )
            }
        )
    }

    /**
     * Parses [uncheckedPostLogoutRedirectUri] and checks it against [Client.allowedPostLogoutRedirectUris],
     * compared as a redirect URI is, returning the validated [URI].
     *
     * Throws a [BusinessException] that is not recoverable, since the logout answers it to the client as a
     * protocol error and sends the end-user nowhere:
     * - `client.post_logout_redirect_uri.missing` where the request names none. OpenID Connect RP-Initiated
     *   Logout 1.0 §2 makes it optional, and this server requires it: see `docs/design/grants.md`.
     * - `client.post_logout_redirect_uri.invalid` where the URL cannot be parsed.
     * - `client.post_logout_redirect_uri.not_allowed` where the client does not declare it.
     */
    fun parseRequestedPostLogoutRedirectUri(
        client: Client,
        uncheckedPostLogoutRedirectUri: String?
    ): URI {
        if (uncheckedPostLogoutRedirectUri.isNullOrBlank()) {
            throw businessExceptionOf("client.post_logout_redirect_uri.missing")
        }
        return parseAllowedUri(
            uncheckedUri = uncheckedPostLogoutRedirectUri,
            allowedUris = client.allowedPostLogoutRedirectUris,
            valueName = "post_logout_redirect_uri",
            invalid = { values, e ->
                BusinessException(
                    recoverable = false,
                    detailsId = "client.post_logout_redirect_uri.invalid",
                    recommendedStatus = BAD_REQUEST,
                    values = values,
                    throwable = e
                )
            },
            notAllowed = { values ->
                BusinessException(
                    recoverable = false,
                    detailsId = "client.post_logout_redirect_uri.not_allowed",
                    recommendedStatus = BAD_REQUEST,
                    values = values + ("clientId" to client.id)
                )
            }
        )
    }

    /**
     * Parses [uncheckedUri] and checks it against [allowedUris], compared as a redirect URI is, returning the
     * parsed [URI].
     *
     * Throws what [invalid] builds where [uncheckedUri] cannot be parsed, given the URL under [valueName] and the
     * parser's `message` beside it, and what [notAllowed] builds where no URL of [allowedUris] matches it, given
     * the URL under [valueName].
     */
    private fun parseAllowedUri(
        uncheckedUri: String,
        allowedUris: List<String>,
        valueName: String,
        invalid: (values: Map<String, String>, throwable: URISyntaxException) -> BusinessException,
        notAllowed: (values: Map<String, String>) -> BusinessException
    ): URI {
        val uri = try {
            URI(uncheckedUri)
        } catch (e: URISyntaxException) {
            throw invalid(mapOf(valueName to uncheckedUri, "message" to (e.message ?: "")), e)
        }
        if (!matchesAllowedRedirectUri(uncheckedUri, allowedUris)) {
            throw notAllowed(mapOf(valueName to uncheckedUri))
        }
        return uri
    }

    /**
     * Returns [uncheckedState], the value a client asks to have sent back in the query of the redirect returning the
     * end-user to it, or null where it is null or blank.
     *
     * Throws a recoverable [BusinessException] `client.return_state.too_long` where it is longer than
     * [RETURN_STATE_MAX_LENGTH] characters: an address too long for the client's own server or proxy to accept would
     * strand the end-user on the way back.
     */
    fun parseRequestedRedirectState(uncheckedState: String?): String? {
        val state = uncheckedState?.takeIf { it.isNotBlank() } ?: return null
        if (state.length > RETURN_STATE_MAX_LENGTH) {
            throw recoverableBusinessExceptionOf(
                "client.return_state.too_long",
                "description.client.return_state.too_long",
                "maxLength" to RETURN_STATE_MAX_LENGTH.toString()
            )
        }
        return state
    }

    /**
     * Returns [uncheckedReturnState], the value a client asks to have sent back with the end-user on returning
     * from an interactive flow session, as [parseRequestedRedirectState] reads it.
     *
     * Throws what [parseRequestedRedirectState] throws, and a recoverable [BusinessException]
     * `client.return_state.invalid_character` where it [cannot be stored][isStorableText]: it is stored with the
     * session until the end-user is sent back.
     */
    fun parseRequestedReturnState(uncheckedReturnState: String?): String? {
        val returnState = parseRequestedRedirectState(uncheckedReturnState) ?: return null
        if (!isStorableText(returnState)) {
            throw recoverableBusinessExceptionOf(
                "client.return_state.invalid_character",
                "description.client.return_state.invalid_character"
            )
        }
        return returnState
    }

    /**
     * Check if [requestedUri] matches any of the [allowedUris] using exact string matching
     * per OAuth 2.1 (section 7.5.3), with loopback port flexibility per RFC 8252.
     *
     * Loopback flexibility: for redirect URIs using `127.0.0.1` or `::1` with `http`/`https`,
     * the port is ignored during matching. This does NOT apply to `localhost`.
     */
    internal fun matchesAllowedRedirectUri(requestedUri: String, allowedUris: List<String>): Boolean {
        // 1. Exact string match (OAuth 2.1 compliance)
        if (allowedUris.contains(requestedUri)) return true

        // 2. Loopback port flexibility (RFC 8252)
        val parsedRequested = try {
            URI(requestedUri)
        } catch (_: URISyntaxException) {
            return false
        }
        val requestedScheme = parsedRequested.scheme ?: return false
        if (requestedScheme != "http" && requestedScheme != "https") return false
        val requestedHost = parsedRequested.host ?: return false
        if (requestedHost != "127.0.0.1" && requestedHost != "[::1]") return false

        return allowedUris.any { allowedUri ->
            val parsedAllowed = try {
                URI(allowedUri)
            } catch (_: URISyntaxException) {
                return@any false
            }
            parsedAllowed.scheme == requestedScheme &&
                    parsedAllowed.host == requestedHost &&
                    parsedAllowed.path == parsedRequested.path &&
                    parsedAllowed.query == parsedRequested.query &&
                    parsedAllowed.fragment == parsedRequested.fragment
        }
    }

    companion object {
        /**
         * Number of characters a `return_state` may hold.
         */
        const val RETURN_STATE_MAX_LENGTH = 512
    }
}
