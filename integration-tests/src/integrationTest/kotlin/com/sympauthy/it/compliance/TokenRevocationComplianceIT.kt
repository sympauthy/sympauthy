package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **a token its client revokes is no longer honoured: a revoked access token
 * introspects as inactive, and a revoked refresh token is refused at the token endpoint, whether the client
 * revoking it authenticates or, being public, sends its `client_id` alone.**
 *
 * Risk: RFC 7009 is only meaningful if revocation is enforced. If a revoked token kept working, a leaked or
 * compromised token could not be contained. RFC 7009 §2.1 validates client credentials only "in case of a
 * confidential client", and §5 lets a public client identify itself with its `client_id`: a public client —
 * usually a page in a browser — that cannot revoke has no way to withdraw a refresh token at sign-out, and
 * the token goes on minting access tokens until it expires.
 *
 * The first scenario has a confidential client obtain an access token via `client_credentials`, introspect it
 * (active), revoke it, then introspect it again (inactive). The second has a public client allowed the
 * refresh grant sign a person up and exchange the code, refresh once to show the grant serves it, revoke the
 * refresh token it now holds with its `client_id` alone, then present that token again and be refused with
 * a 400 `invalid_grant`.
 *
 * Source: [RFC 7009 §2 (Token Revocation)](https://datatracker.ietf.org/doc/html/rfc7009#section-2),
 * [RFC 7009 §2.1 (Revocation Request)](https://datatracker.ietf.org/doc/html/rfc7009#section-2.1) and
 * [RFC 7662 §2.2 (Introspection Response)](https://datatracker.ietf.org/doc/html/rfc7662#section-2.2).
 */
@Tag("compliance")
class TokenRevocationComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a revoked access token introspects as inactive on {0}")
    @EnumSource(Database::class)
    fun revokedAccessTokenIntrospectsAsInactive(database: Database) {
        val confidentialClient = mapOf(
            "clients" to mapOf(
                CONFIDENTIAL_CLIENT_ID to mapOf(
                    "public" to false,
                    "secret" to CONFIDENTIAL_CLIENT_SECRET,
                    "allowed-grant-types" to listOf("client_credentials"),
                ),
            ),
        )

        withContainer(database, confidentialClient) { sympauthy, _ ->
            val accessToken = clientCredentialsToken(sympauthy, CONFIDENTIAL_CLIENT_ID, CONFIDENTIAL_CLIENT_SECRET)

            assertEquals(
                true, introspect(sympauthy, accessToken, CONFIDENTIAL_CLIENT_ID, CONFIDENTIAL_CLIENT_SECRET).active,
                "the freshly issued token should introspect as active",
            )

            revoke(sympauthy, accessToken, CONFIDENTIAL_CLIENT_ID, CONFIDENTIAL_CLIENT_SECRET)

            assertEquals(
                false, introspect(sympauthy, accessToken, CONFIDENTIAL_CLIENT_ID, CONFIDENTIAL_CLIENT_SECRET).active,
                "a revoked token must introspect as inactive",
            )
        }
    }

    @ParameterizedTest(name = "a public client revokes its refresh token on {0}")
    @EnumSource(Database::class)
    fun publicClientRevokesItsRefreshToken(database: Database) {
        val refreshAllowed = mapOf(
            "auth" to mapOf("token" to mapOf("refresh-enabled" to true)),
            "clients" to mapOf(
                clientId to mapOf(
                    "allowed-grant-types" to listOf("authorization_code", "refresh_token"),
                    "allowed-scopes" to REFRESHABLE_SCOPES,
                ),
            ),
        )

        withContainer(database, refreshAllowed, scopes = REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)
            val issued = checkNotNull(tokens.refreshToken) { "the refresh grant should yield a refresh token" }

            val refreshToken = checkNotNull(refresh(sympauthy, registry, issued).refreshToken) {
                "the refresh grant should answer a refresh token"
            }

            revoke(sympauthy, refreshToken, registry)

            assertRefreshRefused(
                sympauthy, registry, refreshToken, 400, "invalid_grant",
                "a revoked refresh token must not be refreshed",
            )
        }
    }

    private companion object {
        const val CONFIDENTIAL_CLIENT_ID = "confidential-client"
        const val CONFIDENTIAL_CLIENT_SECRET = "confidential-client-secret-value"
    }
}
