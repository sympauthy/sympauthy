package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.signInAcceptingConsent
import com.sympauthy.it.signUpAcceptingConsent
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **an authorization request carrying `prompt=consent` asks the person for consent, whatever
 * they consented to before and whatever their audience decides.**
 *
 * - A person accepts `email` on the page for a third-party client, and its next request shows them no page. The one
 *   after carries `prompt=consent`, and the page asks for `email` again.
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
                container(fixture, config(registry, EMAIL_SCOPES, kind = "third-party"), registry)
            },
        ) { _, (registry) ->
            val askedOnSignUp = mutableListOf<String>()
            signUpAcceptingConsent(registry, askedOnSignUp)
            assertEquals(listOf("email"), askedOnSignUp, "the person should be asked for the third-party client")

            val askedOnSignIn = mutableListOf<String>()
            signInAcceptingConsent(registry, askedOnSignIn)
            assertEquals(emptyList<String>(), askedOnSignIn, "without prompt=consent the scope accepted is not asked")

            assertEquals(
                listOf("email"), askedOnPromptConsent(registry),
                "prompt=consent should ask for the scope accepted before",
            )
        }
    }

    @ParameterizedTest(name = "prompt=consent asks under an audience whose consent is automatic on {0}")
    @EnumSource(Database::class)
    fun promptConsentAsksUnderAnAudienceWhoseConsentIsAutomatic(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_AUTOMATIC, scopes = EMAIL_SCOPES) { _, registry ->
            val askedOnSignUp = mutableListOf<String>()
            signUpAcceptingConsent(registry, askedOnSignUp)
            assertEquals(emptyList<String>(), askedOnSignUp, "the audience consents automatically on the sign-up")

            assertEquals(
                listOf("email"), askedOnPromptConsent(registry),
                "prompt=consent should ask whatever the audience decides",
            )
        }
    }

    /**
     * The scopes the consent page asks for on an authorization request of [registry]'s client carrying
     * `prompt=consent`, the person signing in and accepting them.
     */
    private fun askedOnPromptConsent(registry: InteractiveFlowRegistry): List<String> =
        mutableListOf<String>().also { signInAcceptingConsent(registry, it, mapOf("prompt" to "consent")) }
}
