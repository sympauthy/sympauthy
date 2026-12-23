package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **the flow names each language a person may pick for a claim of type `locale` in its own
 * language, out of locale data the running server carries.**
 *
 * The `locale` claim is enabled and declared of type `locale`, an authorization request is driven to the step it
 * lands on, and the languages of the claim are read with its state through
 * `GET /api/v1/flow/claims/{claimId}/locales`. `ja` is answered named *日本語*.
 *
 * A name in its own language is read off locale data the native image carries only for the locales it was built
 * with, so no unit test, run on the JVM, proves a running server has it.
 *
 * Source: [sympauthy#808](https://github.com/sympauthy/sympauthy/issues/808).
 */
@Tag("feature")
class LocaleClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a language is named in its own language on {0}")
    @EnumSource(Database::class)
    fun languageIsNamedInItsOwnLanguage(database: Database) {
        withContainer(database, extraConfig = localeClaimConfig()) { sympauthy, registry ->
            val state = withFlowClient(sympauthy) { flow -> internalState(flow.get(authorizeUrl(sympauthy, registry))) }
            val locales = withApiClient(sympauthy, state = state) { ctx ->
                checkNotNull(ctx.getBean(FlowApi::class.java).listLocales("locale").block()) {
                    "the languages should answer"
                }
            }

            assertEquals("日本語", locales.single { it.id == "ja" }.name)
        }
    }

    /** The `locale` claim enabled with type `locale`. */
    private fun localeClaimConfig(): Map<String, Any> = mapOf(
        "claims" to mapOf("locale" to mapOf("enabled" to true, "type" to "locale")),
    )
}
