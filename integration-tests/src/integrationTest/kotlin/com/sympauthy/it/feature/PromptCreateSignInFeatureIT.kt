package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.httpGet
import com.sympauthy.it.internalState
import com.sympauthy.it.location
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **an end-user an authorization request carrying `prompt=create` sends to the sign-up page
 * may follow its link to the sign-in page, and sign in to the account they already hold.**
 *
 * Risk: a server opening the authorization on signing up alone would lock out an end-user who already holds an
 * account. The authorization still stands on signing in, so the sign-up page it opens on links to the sign-in
 * page, and signing in there hands the client a code.
 *
 * Source: [sympauthy#853](https://github.com/sympauthy/sympauthy/issues/853) — opening the authorization on the
 * sign-up page for `prompt=create`.
 */
@Tag("feature")
class PromptCreateSignInFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "an end-user sent to sign up may follow its link and sign in instead on {0}")
    @EnumSource(Database::class)
    fun endUserSentToSignUpMayFollowItsLinkAndSignInInstead(database: Database) {
        withContainer(database) { sympauthy, registry ->
            signUp(registry)

            val authorize = httpGet(authorizeUrl(sympauthy, registry, mapOf("prompt" to "create")))
            assertTrue(
                authorize.location.orEmpty().startsWith(pageUrl(registry, "sign-up")),
                "prompt=create should send the browser to the sign-up page, was: ${authorize.location}",
            )
            val signInUrl = withApiClient(sympauthy, state = internalState(authorize)) { ctx ->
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
}
