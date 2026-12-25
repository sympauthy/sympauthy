package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.acceptingConsent
import com.sympauthy.it.credentials
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **an authorization request carrying `prompt=consent` asks the person for consent, whatever
 * they consented to before and whatever their audience decides.**
 *
 * - A person accepts `email` on the page for a third-party client. Its next request carries `prompt=consent`, and
 *   the page asks for `email` again.
 * - A person signs up through a first-party client of an `automatic` audience, and is shown no page. Its next request
 *   carries `prompt=consent`, and the page asks for `email`.
 *
 * Source: [OpenID Connect Core 1.0 §3.1.2.1](https://openid.net/specs/openid-connect-core-1_0.html#AuthRequest) —
 * `prompt=consent`: the authorization server prompts the person for consent before returning information to the
 * client.
 */
@Tag("compliance")
class PromptConsentComplianceIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "prompt=consent asks again for a scope accepted before on {0}")
    @EnumSource(Database::class)
    fun promptConsentAsksAgainForAScopeAcceptedBefore(database: Database) {
        withCustomContainer(
            database,
            listOf({ registry(scopes = EMAIL_SCOPES) }),
            build = { fixture, (registry) ->
                container(fixture, config(registry, EMAIL_SCOPES) and thirdParty(registry), registry)
            },
        ) { sympauthy, (registry) ->
            val askedOnSignUp = mutableListOf<String>()
            registry.newFlow().withSignUpHandler { credentials() }.acceptingConsent(askedOnSignUp).run()
            assertEquals(listOf("email"), askedOnSignUp, "the third-party client should be asked on the sign-up")

            assertEquals(
                listOf("email"), askedOnPromptConsent(sympauthy, registry),
                "prompt=consent should ask for the scope accepted before",
            )
        }
    }

    @ParameterizedTest(name = "prompt=consent asks under an audience whose consent is automatic on {0}")
    @EnumSource(Database::class)
    fun promptConsentAsksUnderAnAudienceWhoseConsentIsAutomatic(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_AUTOMATIC, scopes = EMAIL_SCOPES) { sympauthy, registry ->
            val askedOnSignUp = mutableListOf<String>()
            val signedUp = registry.newFlow().withSignUpHandler { credentials() }.acceptingConsent(askedOnSignUp).run()
            assertNotNull(signedUp.code(), "the sign-up should hand the client a code")
            assertEquals(emptyList<String>(), askedOnSignUp, "the audience consents automatically on the sign-up")

            assertEquals(
                listOf("email"), askedOnPromptConsent(sympauthy, registry),
                "prompt=consent should ask whatever the audience decides",
            )
        }
    }

    /**
     * The scopes the consent page asks for on an authorization request of [registry]'s client carrying
     * `prompt=consent`, the person signing in and accepting them.
     */
    private fun askedOnPromptConsent(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): List<String> {
        val asked = mutableListOf<String>()
        val result = runAuthorization(
            sympauthy, registry,
            mapOf("scope" to EMAIL_SCOPES.joinToString(" "), "prompt" to "consent"),
            registry.newFlow()
                .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
                .acceptingConsent(asked),
        )
        assertEquals(FlowOutcome.SUCCESS, result.outcome(), "accepting should complete the authorization")
        return asked
    }

    private companion object {
        val EMAIL_SCOPES = listOf("openid", "email")
    }
}
