package com.sympauthy.it.feature

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.signInAcceptingConsent
import com.sympauthy.it.signUpAcceptingConsent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **a person is asked on the consent page before a third-party client, or a first-party client of
 * a `prompted` audience, reads their data, and only for the scopes they have not accepted there before.**
 *
 * - A person signing up through a third-party client asking for `email` is asked for it. The client's next
 *   authorization asks for `email` and `profile`, and the page asks them for `profile` alone.
 * - A person signing up through a first-party client of a `prompted` audience is asked for `email`.
 * - A person signing up through a first-party client of an `automatic` audience is shown no page.
 *
 * Source: [sympauthy#906](https://github.com/sympauthy/sympauthy/issues/906) — the consent step, observed on a
 * running server.
 */
@Tag("feature")
class ConsentPageFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a person is asked for a third-party client only for scopes not accepted before on {0}")
    @EnumSource(Database::class)
    fun personIsAskedForAThirdPartyClientOnlyForTheScopesNotAcceptedBefore(database: Database) {
        withCustomContainer(
            database,
            listOf({ registry(scopes = EMAIL_SCOPES) }),
            build = { fixture, (registry) ->
                container(fixture, config(registry, WIDER_SCOPES, kind = "third-party"), registry)
            },
        ) { _, (registry) ->
            val askedOnSignUp = mutableListOf<String>()
            signUpAcceptingConsent(registry, askedOnSignUp)
            assertEquals(listOf("email"), askedOnSignUp, "the sign-up should ask for the scope the client asked")

            val askedOnWidening = mutableListOf<String>()
            signInAcceptingConsent(registry.withScopes(*WIDER_SCOPES.toTypedArray()), askedOnWidening)
            assertEquals(listOf("profile"), askedOnWidening, "the page should leave out the scope accepted before")
        }
    }

    @ParameterizedTest(name = "a person is asked for a first-party client of a prompted audience on {0}")
    @EnumSource(Database::class)
    fun personIsAskedForAFirstPartyClientOfAPromptedAudience(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_PROMPTED, scopes = EMAIL_SCOPES) { _, registry ->
            val asked = mutableListOf<String>()
            signUpAcceptingConsent(registry, asked)
            assertEquals(listOf("email"), asked, "the audience prompts its consent")
        }
    }

    @ParameterizedTest(name = "a person is not asked for a first-party client of an automatic audience on {0}")
    @EnumSource(Database::class)
    fun personIsNotAskedForAFirstPartyClientOfAnAutomaticAudience(database: Database) {
        withContainer(database, FIRST_PARTY_CONSENT_AUTOMATIC, scopes = EMAIL_SCOPES) { _, registry ->
            val asked = mutableListOf<String>()
            signUpAcceptingConsent(registry, asked)
            assertEquals(emptyList<String>(), asked, "the audience consents automatically, so no page is shown")
        }
    }

    private companion object {
        val WIDER_SCOPES = EMAIL_SCOPES + "profile"
    }
}
