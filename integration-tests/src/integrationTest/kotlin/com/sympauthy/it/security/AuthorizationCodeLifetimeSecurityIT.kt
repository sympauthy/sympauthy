package com.sympauthy.it.security

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Security scenario — **an authorization code is exchangeable for a lifetime of its own and not for whatever
 * is left of the interactive flow session that issued it, and one presented past that lifetime is refused as
 * expired and revokes nothing.**
 *
 * Risk: a code is what leaks — into a log, a browser's history, a `Referer` — so how long it can be
 * exchanged is how long a leaked one is worth something. A code that lived as long as its session would have
 * that lifetime depend on how fast the person signed in, and a code whose exchange read its session would die
 * with it however recently it was issued. The revocation a replayed code triggers exists for a code exchanged
 * by somebody before the client, and both exchange it within its lifetime, so a code presented after it has
 * no such race to answer.
 *
 * Every exchange goes through the generated client with the verifier of the code's own challenge, so a
 * refusal is the code's lifetime and nothing else the token endpoint checks. The first scenario gives the
 * flow a few seconds and codes their default minute, and exchanges a code once the session that issued it has
 * expired: tokens are issued. The second gives codes a lifetime of a few seconds, has a confidential client
 * exchange its code, waits past the code's lifetime and exchanges it again: the second exchange is refused
 * with `invalid_grant`, and the tokens of the first still introspect as active.
 *
 * Source: [sympauthy#590](https://github.com/sympauthy/sympauthy/issues/590).
 */
@Tag("security")
class AuthorizationCodeLifetimeSecurityIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a code is exchanged once the session that issued it has expired on {0}")
    @EnumSource(Database::class)
    fun codeIsExchangedOnceTheSessionThatIssuedItHasExpired(database: Database) {
        val shortFlows = mapOf("auth" to mapOf("interactive-flow" to mapOf("expiration" to "${FLOW_SECONDS}s")))

        withContainer(database, shortFlows) { sympauthy, registry ->
            val result = signUp(registry)

            // Past the time the flow was allowed from its start, and well inside the code's own minute.
            Thread.sleep((FLOW_SECONDS + 1) * 1000)

            checkNotNull(exchange(sympauthy, registry, result).accessToken) {
                "a code must be exchangeable after its session expired"
            }
        }
    }

    @ParameterizedTest(name = "a spent code presented past its lifetime revokes nothing on {0}")
    @EnumSource(Database::class)
    fun spentCodePresentedPastItsLifetimeRevokesNothing(database: Database) {
        val confidentialClient = Client.confidentialClient(clientId, CLIENT_SECRET)

        withContainer(database, SHORT_CODES, confidentialClient) { sympauthy, registry ->
            val result = signUp(registry)
            val accessToken = checkNotNull(exchange(sympauthy, registry, result).accessToken) {
                "the first exchange should return an access token"
            }

            Thread.sleep((CODE_LIFETIME_SECONDS + 1) * 1000)

            assertExchangeRefused(
                sympauthy, registry, result, 400, "invalid_grant", "a code past its lifetime must be refused",
            )
            assertEquals(
                true, introspect(sympauthy, accessToken, registry).active,
                "a code presented past its lifetime must not revoke what its first exchange was issued",
            )
        }
    }

    private companion object {
        const val CLIENT_SECRET = "authorization-code-lifetime-secret-value"

        /** Long enough for a client to exchange a code it was just redirected with, on a slow runner too. */
        const val CODE_LIFETIME_SECONDS = 10L

        /** Long enough for the mock frontend to sign a person up, on a slow runner too. */
        const val FLOW_SECONDS = 30L

        val SHORT_CODES = mapOf(
            "auth" to mapOf("authorization-code" to mapOf("expiration" to "${CODE_LIFETIME_SECONDS}s")),
        )
    }
}
