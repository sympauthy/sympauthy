package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **a client signs a person out by sending them to the `end_session_endpoint` with
 * the id token it holds, and is redirected only to a URL it registered.**
 *
 * Risk: a browser-based client signing a person out tells the provider nothing unless it can reach a
 * logout endpoint, and its refresh token goes on minting access tokens until it expires. A logout that
 * redirects to a URL nobody registered turns the endpoint into an open redirector.
 *
 * A client allowed the refresh grant and declaring a post-logout redirect URI signs a person up and
 * exchanges the code. A logout naming an unregistered URL is refused with `invalid_request`, and the
 * refresh token still works. A logout with the id token, the registered URL and a `state` answers `303`
 * to that URL with the `state`, and the refresh token is refused with `invalid_grant`. The same logout
 * sent as a form does the same.
 *
 * Source: [OpenID Connect RP-Initiated Logout 1.0 §2 (RP-Initiated Logout) and §3 (Redirection to RP
 * After Logout)](https://openid.net/specs/openid-connect-rpinitiated-1_0.html#RPLogout).
 */
@Tag("compliance")
class RpInitiatedLogoutComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a logout refuses an unregistered redirect and revokes the grant of its id token on {0}")
    @EnumSource(Database::class)
    fun logoutRefusesAnUnregisteredRedirectAndRevokesTheGrantOfItsIdToken(database: Database) {
        withContainer(database, logoutAllowed, scopes = REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)
            val idToken = requireIdToken(tokens.idToken)
            val refreshToken = checkNotNull(tokens.refreshToken) { "the refresh grant should yield a refresh token" }
            val endpoint = checkNotNull(discovery(sympauthy).endSessionEndpoint) {
                "the discovery document should name the end_session_endpoint"
            }

            val refused = httpGet(logoutUrl(endpoint, idToken, "https://elsewhere.example.com/signed-out"))
            assertEquals(400, refused.statusCode(), "an unregistered post_logout_redirect_uri must be refused")
            assertEquals(
                null, refused.headers().firstValue("Location").orElse(null),
                "a refused logout must not redirect",
            )
            assertNotNull(refresh(sympauthy, registry, refreshToken).accessToken)

            val loggedOut = httpGet(logoutUrl(endpoint, idToken, SIGNED_OUT_URI, state = "abc"))
            assertEquals(303, loggedOut.statusCode(), "a logout must redirect to post_logout_redirect_uri")
            assertEquals(
                "$SIGNED_OUT_URI?state=abc", loggedOut.headers().firstValue("Location").orElse(null),
                "a logout must carry the state it was sent",
            )
            assertRefreshRefused(
                sympauthy, registry, refreshToken, 400, "invalid_grant",
                "the refresh token of a grant logged out must not be refreshed",
            )
        }
    }

    @ParameterizedTest(name = "a logout sent as a form revokes what the id token was issued under on {0}")
    @EnumSource(Database::class)
    fun logoutSentAsAFormRevokesWhatTheIdTokenWasIssuedUnder(database: Database) {
        withContainer(database, logoutAllowed, scopes = REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)
            val refreshToken = checkNotNull(tokens.refreshToken) { "the refresh grant should yield a refresh token" }
            val endpoint = checkNotNull(discovery(sympauthy).endSessionEndpoint)

            val loggedOut = httpPostForm(
                endpoint,
                mapOf(
                    "id_token_hint" to requireIdToken(tokens.idToken),
                    "post_logout_redirect_uri" to SIGNED_OUT_URI,
                ),
            )

            assertEquals(303, loggedOut.statusCode(), "a logout must redirect to post_logout_redirect_uri")
            assertEquals(SIGNED_OUT_URI, loggedOut.headers().firstValue("Location").orElse(null))
            assertRefreshRefused(
                sympauthy, registry, refreshToken, 400, "invalid_grant",
                "the refresh token of a grant logged out must not be refreshed",
            )
        }
    }

    private val logoutAllowed = mapOf(
        "auth" to mapOf("token" to mapOf("refresh-enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf(
                "allowed-grant-types" to listOf("authorization_code", "refresh_token"),
                "allowed-scopes" to REFRESHABLE_SCOPES,
                "allowed-post-logout-redirect-uris" to listOf(SIGNED_OUT_URI),
            ),
        ),
    )

    private fun logoutUrl(endpoint: String, idToken: String, postLogoutRedirectUri: String, state: String? = null) =
        endpoint + "?id_token_hint=" + encode(idToken) +
            "&post_logout_redirect_uri=" + encode(postLogoutRedirectUri) +
            (state?.let { "&state=" + encode(it) } ?: "")

    private companion object {
        const val SIGNED_OUT_URI = "https://app.example.com/signed-out"
    }
}
