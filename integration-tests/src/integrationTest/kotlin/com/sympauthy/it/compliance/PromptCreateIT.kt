package com.sympauthy.it.compliance

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import com.sympauthy.testcontainers.flow.FlowStep
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **an authorization request carrying `prompt=create` shows the end-user the sign-up page,
 * from which they may still sign in, and the discovery document lists `create`.**
 *
 * Risk: a client asking for an account to be created would otherwise leave the end-user on the sign-in page,
 * looking for the link to sign up; and a server opening the authorization on signing up alone would lock out an
 * end-user who already holds an account. The authorization still stands on signing in, so the sign-up page is
 * served beside it: signing up there hands the client a code, and so does following its link to the sign-in page
 * and signing in to an existing account. Where the audience of the client takes no sign-up, `create` is ignored and
 * the end-user is shown the sign-in page. `none` beside `create` is still `invalid_request`, answered at the
 * `redirect_uri`.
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
            assertEquals(listOf(FlowStep.Type.SIGN_UP, FlowStep.Type.COMPLETED), flow.stepTypes())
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

    @ParameterizedTest(name = "an end-user sent to sign up may follow its link and sign in instead on {0}")
    @EnumSource(Database::class)
    fun signUpPageLeadsToSignIn(database: Database) {
        withContainer(database) { sympauthy, registry ->
            signUp(registry)

            val state = withFlowClient(sympauthy) {
                internalState(it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "create"))))
            }
            val signInUrl = withApiClient(sympauthy, state = state) { ctx ->
                ctx.getBean(FlowApi::class.java).getSignUpConfiguration().block()?.signInRedirectUrl
            } ?: error("the sign-up page should link to the sign-in page")

            val result = registry.newFlow()
                .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
                .driveFrom(signInUrl, registry.redirectUri(), registry.redirectUri())
                .drive()
            assertEquals(FlowOutcome.SUCCESS, result.outcome(), "signing in from the sign-up page should complete")
            assertNotNull(result.terminalParam("code"), "completing should hand the client a code")
        }
    }

    @ParameterizedTest(name = "prompt=create is ignored where the audience takes no sign-up on {0}")
    @EnumSource(Database::class)
    fun promptCreateIsIgnoredWhereSigningUpIsNotAllowed(database: Database) {
        withContainer(database, SIGN_UP_DISABLED) { sympauthy, registry ->
            val authorize = withFlowClient(sympauthy) {
                it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "create")))
            }
            assertEquals(303, authorize.status, "authorize should redirect the browser to the first page")
            assertTrue(
                authorize.location.orEmpty().startsWith(pageUrl(registry, "sign-in")),
                "prompt=create should be served as if absent, was: ${authorize.location}",
            )
            assertNull(queryParam(authorize.location.orEmpty(), "error"), "nothing should be refused")
        }
    }

    /** The URL of [registry]'s flow page named [page], as the flow declares it to the server. */
    private fun pageUrl(registry: InteractiveFlowRegistry, page: String): String =
        registry.flowProperties().entries.single { it.key.endsWith(".$page") }.value

    private companion object {
        val SIGN_UP_DISABLED: Map<String, Any> = mapOf(
            "audiences" to mapOf("default" to mapOf("sign-up-enabled" to false)),
        )
    }
}
