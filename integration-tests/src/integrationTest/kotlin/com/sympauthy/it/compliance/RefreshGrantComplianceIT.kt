package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **every id token names the access token issued in the same response as its
 * `at_hash`, at sign-in and at each refresh, and the refresh grant reissues the identity, not only the
 * access token.**
 *
 * Risk: `at_hash` is what lets a client detect an access token substituted for the one the authorization
 * server issued alongside the identity it just verified (OpenID Connect Core §3.1.3.6). This server already
 * refuses a provider's `id_token` whose `at_hash` does not match, so a claim it omitted or computed over
 * the wrong string would hold third parties to a rule it did not keep. A refreshed id token carrying a stale
 * `at_hash` would let that mitigation pass on a token pair it was never computed over.
 *
 * A confidential client signs a user up and exchanges the code: the signature-verified `id_token` carries the
 * hash of the `access_token` the client actually received. It then presents the refresh token at the token
 * endpoint. The response must carry a new `id_token` beside the new `access_token`: the same subject and
 * audience as the one issued at sign-in, freshly signed, and binding the access token returned with it
 * rather than the one it replaced.
 *
 * Source: [OpenID Connect Core 1.0 §3.1.3.6 (ID Token)](
 * https://openid.net/specs/openid-connect-core-1_0.html#CodeIDToken) and
 * [OpenID Connect Core 1.0 §12.2 (Successful Refresh Response)](
 * https://openid.net/specs/openid-connect-core-1_0.html#RefreshingAccessToken).
 */
@Tag("compliance")
class RefreshGrantComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the id_token binds the access token issued with it, at sign-in and at refresh, on {0}")
    @EnumSource(Database::class)
    fun idTokenBindsTheAccessTokenIssuedWithItAtSignInAndAtRefresh(database: Database) {
        val refreshEnabled = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to true)))
        val confidentialClient = Client.confidentialClient(clientId, CLIENT_SECRET)

        withContainer(database, refreshEnabled, confidentialClient, REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)
            val idToken = requireIdToken(tokens.idToken)
            val refreshToken = checkNotNull(tokens.refreshToken) { "refresh-enabled should yield a refresh token" }

            val claims = verifyIdTokenSignature(sympauthy, idToken)
            assertEquals(
                expectedAtHash(tokens.accessToken),
                claims.getStringClaim("at_hash"),
                "the at_hash must be the left half of the access token hash (OIDC token-substitution mitigation)",
            )

            val refreshed = refresh(sympauthy, registry, refreshToken)
            val refreshedAccessToken = refreshed.accessToken
            val refreshedIdToken = checkNotNull(refreshed.idToken) {
                "the refresh response should carry an id_token, was: $refreshed"
            }
            assertNotEquals(idToken, refreshedIdToken, "the refresh grant should issue a new id_token")

            val refreshedClaims = verifyIdTokenSignature(sympauthy, refreshedIdToken)
            assertEquals(claims.subject, refreshedClaims.subject, "the refreshed id_token names the same subject")
            assertEquals(claims.audience, refreshedClaims.audience, "the refreshed id_token names the same audience")

            assertEquals(
                expectedAtHash(refreshedAccessToken),
                refreshedClaims.getStringClaim("at_hash"),
                "the refreshed id_token must bind the access token issued with it, not the one it replaced",
            )
        }
    }

    private companion object {
        const val CLIENT_SECRET = "confidential-flow-secret-value"
    }
}
