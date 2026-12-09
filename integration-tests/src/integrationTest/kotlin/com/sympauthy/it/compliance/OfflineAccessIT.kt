package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **a client is issued a refresh token only when it asks for `offline_access`, and
 * one asked for where no refresh token can be issued is ignored rather than refused.**
 *
 * A confidential client allowed the refresh grant signs a person up and exchanges the code, once per
 * request. Asking for `openid offline_access` is answered with a refresh token, `offline_access` listed in
 * the `scope` of the exchange and of the refresh it then makes. Asking for `openid` alone is answered with
 * none. Asking for `offline_access` alone is answered with a refresh token and no id token, the scope being
 * honoured for a plain OAuth 2.0 request as much as an OpenID Connect one. With refresh tokens turned off,
 * asking for `openid offline_access` still completes, answered with no refresh token and a `scope` without
 * `offline_access`.
 *
 * Source: [OpenID Connect Core 1.0 §11 (Offline Access)](
 * https://openid.net/specs/openid-connect-core-1_0.html#OfflineAccess).
 */
@Tag("compliance")
class OfflineAccessIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a client asking for offline_access is issued a refresh token on {0}")
    @EnumSource(Database::class)
    fun clientAskingForOfflineAccessIsIssuedARefreshToken(database: Database) {
        withContainer(database, REFRESH_ENABLED, confidentialClient(), REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)

            assertNotNull(tokens.idToken, "a request asking for openid should be issued an id_token")
            val refreshToken = checkNotNull(tokens.refreshToken) {
                "a request asking for offline_access should be issued a refresh token"
            }
            assertEquals(
                REFRESHABLE_SCOPES.toSet(), scopesOf(tokens.scope),
                "the exchange should list offline_access among the scopes granted",
            )

            val refreshed = refresh(sympauthy, registry, refreshToken)
            assertEquals(
                REFRESHABLE_SCOPES.toSet(), scopesOf(refreshed.scope),
                "the refresh should list offline_access among the scopes granted",
            )
        }
    }

    @ParameterizedTest(name = "a client not asking for offline_access is issued no refresh token on {0}")
    @EnumSource(Database::class)
    fun clientNotAskingForOfflineAccessIsIssuedNoRefreshToken(database: Database) {
        withContainer(database, REFRESH_ENABLED, confidentialClient()) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)

            assertNotNull(tokens.idToken, "a request asking for openid should be issued an id_token")
            assertNull(tokens.refreshToken, "a request not asking for offline_access must be issued no refresh token")
        }
    }

    @ParameterizedTest(name = "offline_access is honoured without openid on {0}")
    @EnumSource(Database::class)
    fun offlineAccessIsHonouredWithoutOpenId(database: Database) {
        withContainer(database, REFRESH_ENABLED, confidentialClient(), listOf(OFFLINE_ACCESS)) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)

            assertNotNull(tokens.refreshToken, "a request asking for offline_access should be issued a refresh token")
            assertNull(tokens.idToken, "a request not asking for openid must be issued no id_token")
            assertEquals(setOf(OFFLINE_ACCESS), scopesOf(tokens.scope))
        }
    }

    @ParameterizedTest(name = "offline_access is dropped where refresh tokens are turned off on {0}")
    @EnumSource(Database::class)
    fun offlineAccessIsDroppedWhereRefreshTokensAreOff(database: Database) {
        val refreshDisabled = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to false)))

        withContainer(database, refreshDisabled, confidentialClient(), REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)

            assertNull(tokens.refreshToken, "no refresh token may be issued while refresh tokens are turned off")
            assertEquals(
                setOf("openid"), scopesOf(tokens.scope),
                "offline_access should be left out of the scopes granted rather than refuse the request",
            )
        }
    }

    private fun confidentialClient() = Client.confidentialClient(clientId, CLIENT_SECRET)

    private fun scopesOf(scope: String?): Set<String> = scope?.split(" ")?.toSet().orEmpty()

    private companion object {
        const val CLIENT_SECRET = "confidential-flow-secret-value"
        const val OFFLINE_ACCESS = "offline_access"
        val REFRESH_ENABLED = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to true)))
    }
}
