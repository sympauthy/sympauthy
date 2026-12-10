package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **an authorization request carrying `prompt=create` shows the end-user the sign-up page,
 * and the discovery document lists `create`.**
 *
 * Risk: a client asking for an account to be created would otherwise leave the end-user on the sign-in page,
 * looking for the link to sign up. The authorize endpoint sends the browser to the sign-up page, and signing up
 * there hands the client a code whose id token states when the sign-up proved the end-user. `none` beside
 * `create` is still `invalid_request`, answered at the `redirect_uri`.
 *
 * Source: [OpenID Connect Prompt Create 1.0 §4](https://openid.net/specs/openid-connect-prompt-create-1_0.html)
 * and [OpenID Connect Core 1.0 §3.1.2.1](https://openid.net/specs/openid-connect-core-1_0.html#AuthRequest).
 */
@Tag("compliance")
class PromptCreateIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "prompt=create opens the authorization on the sign-up page on {0}")
    @EnumSource(Database::class)
    fun promptCreateOpensOnTheSignUpPage(database: Database) {
        withContainer(database) { sympauthy, registry ->
            assertTrue(
                discovery(sympauthy).promptValuesSupported.any { it.value == "create" },
                "the discovery document should list create among the prompt values it serves",
            )

            val authorize = withFlowClient(sympauthy) {
                it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "create")))
            }
            assertEquals(303, authorize.status, "authorize should redirect the browser to the first page")
            assertTrue(
                authorize.location.orEmpty().startsWith(pageUrl(registry, "sign-up")),
                "prompt=create should send the browser to the sign-up page, was: ${authorize.location}",
            )

            val flow = registry.newFlow()
                .withAuthorizationParam("prompt", "create login")
                .withSignUpHandler { credentials() }
            val tokens = exchange(sympauthy, registry, flow.run())
            val idClaims = verifyIdTokenSignature(sympauthy, requireIdToken(tokens.idToken))
            assertNotNull(idClaims.subject, "the id token should name the account signed up")
            assertNotNull(idClaims.getLongClaim("auth_time"), "the id token should state when the sign-up proved it")

            val silent = withFlowClient(sympauthy) {
                it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "none create")))
            }
            val redirect = silent.location.orEmpty()
            assertTrue(
                redirect.startsWith(registry.redirectUri()),
                "prompt=none create should be answered at the redirect_uri, was: $redirect",
            )
            assertEquals("invalid_request", queryParam(redirect, "error"), "none beside create is refused")
        }
    }
}
