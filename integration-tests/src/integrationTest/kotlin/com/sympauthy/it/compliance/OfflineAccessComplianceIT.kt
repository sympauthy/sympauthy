package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **a client asking for `offline_access` is issued a refresh token, and the scope is
 * carried across the exchange and the refresh.**
 *
 * A confidential client allowed the refresh grant signs a person up asking for `openid offline_access` and
 * exchanges the code. It is answered with a refresh token, `offline_access` listed in the `scope` of the
 * exchange and of the refresh it then makes.
 *
 * Source: [OpenID Connect Core 1.0 §11 (Offline Access)](
 * https://openid.net/specs/openid-connect-core-1_0.html#OfflineAccess).
 */
@Tag("compliance")
class OfflineAccessComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a client asking for offline_access is issued a refresh token on {0}")
    @EnumSource(Database::class)
    fun clientAskingForOfflineAccessIsIssuedARefreshToken(database: Database) {
        withContainer(database, REFRESH_ENABLED, confidentialClient(), REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)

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

    private fun confidentialClient() = Client.confidentialClient(clientId, CLIENT_SECRET)

    private fun scopesOf(scope: String?): Set<String> = scope?.split(" ")?.toSet().orEmpty()

    private companion object {
        const val CLIENT_SECRET = "confidential-flow-secret-value"
        val REFRESH_ENABLED = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to true)))
    }
}
