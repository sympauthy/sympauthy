package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.assertOAuthError
import com.sympauthy.it.generatePkce
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * Compliance scenario — **the token endpoint must reject the exchange of a code issued against a
 * `code_challenge` unless it presents the `code_verifier` that challenge was computed from, with
 * `invalid_grant` (HTTP 400).**
 *
 * Risk: PKCE is what protects a public client's authorization code from being redeemed by an attacker
 * who intercepts it. Per RFC 7636 §4.6 a verifier is mandatory whenever a challenge was recorded, and its
 * transform must equal the stored challenge. A server accepting a verifier that does not hash to the
 * challenge would let a stolen code be exchanged with any verifier, and one skipping the check when no
 * verifier is present would let it be exchanged by dropping the parameter — the PKCE-downgrade attack.
 *
 * This drives a real sign-up, which sends a challenge, to obtain a genuine authorization code, then
 * exchanges it presenting either a fresh verifier that does not match or no verifier at all, and asserts
 * a 400 `invalid_grant`.
 *
 * Source: [RFC 7636 §4.6 (Server verifies code_verifier)](https://datatracker.ietf.org/doc/html/rfc7636#section-4.6).
 */
@Tag("compliance")
class PkceVerificationComplianceIT : AbstractSympauthyIT() {

    /** The `code_verifier` an exchange presents in place of the one the code's challenge was computed from. */
    enum class PresentedVerifier(private val label: String) {
        MISMATCHED("a mismatched"),
        MISSING("a missing");

        override fun toString(): String = label
    }

    @ParameterizedTest(name = "token endpoint rejects {1} code_verifier with invalid_grant on {0}")
    @MethodSource("presentedVerifiersAcrossDatabases")
    fun tokenEndpointRejectsAnUnverifiedCodeVerifierWithInvalidGrant(database: Database, presented: PresentedVerifier) {
        withContainer(database) { sympauthy, registry ->
            val signedUp = signUp(registry)
            val verifier = when (presented) {
                PresentedVerifier.MISMATCHED -> generatePkce().verifier
                PresentedVerifier.MISSING -> null
            }

            val response = exchangeCode(sympauthy, registry, signedUp, mapOf("code_verifier" to verifier))

            assertOAuthError(response, 400, "invalid_grant", "$presented verifier must be rejected")
        }
    }

    private companion object {
        @JvmStatic
        fun presentedVerifiersAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database ->
                PresentedVerifier.entries.map { presented -> Arguments.of(database, presented) }
            }
    }
}
