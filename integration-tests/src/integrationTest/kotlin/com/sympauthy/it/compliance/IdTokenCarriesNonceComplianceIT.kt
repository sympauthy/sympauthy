package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.credentials
import com.sympauthy.it.requireIdToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **the issued `id_token` must carry the `nonce` from the authorization request,
 * unchanged.**
 *
 * Risk: the `nonce` binds an ID token to the specific authentication request a client initiated
 * (OpenID Connect Core §3.1.3.7 / §15.5.2). A client rejects an `id_token` whose `nonce` does not match
 * the one it sent, which defeats ID-token replay/injection. If the server dropped or altered the
 * `nonce`, that mitigation would silently break.
 *
 * This drives a sign-up with a known `nonce`, exchanges the code, and asserts the (signature-verified)
 * `id_token` echoes exactly that `nonce`.
 *
 * Source: [OpenID Connect Core 1.0 §3.1.3.7 (ID Token Validation)](https://openid.net/specs/openid-connect-core-1_0.html#IDTokenValidation)
 * and [§15.5.2 (Nonce Implementation Notes)](https://openid.net/specs/openid-connect-core-1_0.html#NonceNotes).
 */
@Tag("compliance")
class IdTokenCarriesNonceComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "id_token echoes the request nonce on {0}")
    @EnumSource(Database::class)
    fun idTokenEchoesTheRequestNonce(database: Database) {
        withContainer(database) { sympauthy, registry ->
            val nonce = "integration-test-nonce-Xy7Zq"

            val signedUp = registry.newFlow()
                .withNonce(nonce)
                .withSignUpHandler { credentials() }
                .run()
            val tokens = exchange(sympauthy, registry, signedUp)

            val claims = verifyIdTokenSignature(sympauthy, requireIdToken(tokens.idToken))

            assertEquals(
                nonce,
                claims.getStringClaim("nonce"),
                "the id_token must echo the request nonce unchanged (OIDC replay mitigation)",
            )
        }
    }
}
