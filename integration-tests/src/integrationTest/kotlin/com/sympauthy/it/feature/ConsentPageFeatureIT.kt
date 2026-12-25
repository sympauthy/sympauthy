package com.sympauthy.it.feature

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.acceptingConsent
import com.sympauthy.it.credentials
import com.sympauthy.testcontainers.flow.AuthorizationResult
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **a person is asked on the consent page before a third-party client, or a first-party client of
 * a `prompted` audience, reads their data, and only for the scopes they have not accepted there before.**
 *
 * - A third-party client asking for `email` is asked for it on the person's sign-up. Its next authorization asks for
 *   `email` and `profile`, and the page lists `profile` alone.
 * - A first-party client of a `prompted` audience is asked for `email` on the person's sign-up.
 * - A first-party client of an `automatic` audience is answered a code without a page.
 *
 * Source: [sympauthy#906](https://github.com/sympauthy/sympauthy/issues/906) — the consent step, observed on a
 * running server.
 */
@Tag("feature")
class ConsentPageFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a third-party client is asked only for the scopes not accepted before on {0}")
    @EnumSource(Database::class)
    fun thirdPartyClientIsAskedOnlyForTheScopesNotAcceptedBefore(database: Database) {
        withCustomContainer(
            database,
            listOf({ registry(scopes = EMAIL_SCOPES) }),
            build = { fixture, (registry) ->
                container(fixture, config(registry, WIDER_SCOPES) and thirdParty(registry), registry)
            },
        ) { sympauthy, (registry) ->
            val askedOnSignUp = mutableListOf<String>()
            assertNotNull(signUpAccepting(registry, askedOnSignUp).code(), "accepting should hand the client a code")
            assertEquals(listOf("email"), askedOnSignUp, "the sign-up should ask for the scope the client asked")

            val askedOnWidening = mutableListOf<String>()
            val widened = runAuthorization(
                sympauthy, registry, mapOf("scope" to WIDER_SCOPES.joinToString(" ")),
                registry.newFlow()
                    .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
                    .acceptingConsent(askedOnWidening),
            )
            assertEquals(FlowOutcome.SUCCESS, widened.outcome(), "the wider authorization should complete")
            assertEquals(listOf("profile"), askedOnWidening, "the page should leave out the scope accepted before")
        }
    }

    @ParameterizedTest(name = "a first-party client of a prompted audience is asked on {0}")
    @EnumSource(Database::class)
    fun firstPartyClientOfAPromptedAudienceIsAsked(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_PROMPTED, scopes = EMAIL_SCOPES) { _, registry ->
            val asked = mutableListOf<String>()
            assertNotNull(signUpAccepting(registry, asked).code(), "accepting should hand the client a code")
            assertEquals(listOf("email"), asked, "the audience prompts its consent")
        }
    }

    @ParameterizedTest(name = "a first-party client of an automatic audience is not asked on {0}")
    @EnumSource(Database::class)
    fun firstPartyClientOfAnAutomaticAudienceIsNotAsked(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_AUTOMATIC, scopes = EMAIL_SCOPES) { _, registry ->
            val asked = mutableListOf<String>()
            assertNotNull(signUpAccepting(registry, asked).code(), "the sign-up should hand the client a code")
            assertEquals(emptyList<String>(), asked, "the audience consents automatically, so no page is shown")
        }
    }

    /** Signs a person up through [registry]'s flow, accepting every consent page and adding its scopes to [asked]. */
    private fun signUpAccepting(registry: InteractiveFlowRegistry, asked: MutableList<String>): AuthorizationResult =
        registry.newFlow()
            .withSignUpHandler { credentials() }
            .acceptingConsent(asked)
            .run()

    private companion object {
        val EMAIL_SCOPES = listOf("openid", "email")
        val WIDER_SCOPES = listOf("openid", "email", "profile")
    }
}
