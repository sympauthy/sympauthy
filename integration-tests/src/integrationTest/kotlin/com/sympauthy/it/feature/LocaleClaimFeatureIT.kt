package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.LocaleResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **the flow lists the languages a person may pick for a claim of type `locale`, each
 * named in its own language.**
 *
 * The `locale` claim is enabled and declared of type `locale`, an authorization request is driven to the
 * step it lands on, and the languages of the claim are read with its state through
 * `GET /api/v1/flow/claims/{claimId}/locales`.
 * Where the claim allows any value, every language ISO 639-1 gives a code to is answered without a region,
 * ordered by tag, `fr` named *français* and `ja` *日本語*; where it is restricted with `allowed-values`, the
 * entries are answered in their canonical form, `en-us` as `en-US`, and nothing else.
 *
 * A name in its own language is read off locale data the native image carries only for the locales it was
 * built with, so no unit test, run on the JVM, proves a running server has it.
 *
 * Issue: [#808](https://github.com/sympauthy/sympauthy/issues/808).
 */
@Tag("feature")
class LocaleClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "every language is listed in its own language on {0}")
    @EnumSource(Database::class)
    fun listsEveryLanguageInItsOwnLanguage(database: Database) {
        withContainer(database, extraConfig = localeClaimConfig()) { sympauthy, registry ->
            val locales = listLocales(sympauthy, registry)

            val names = locales.associate { it.id to it.name }
            assertEquals("français", names["fr"])
            assertEquals("Deutsch", names["de"])
            assertEquals("日本語", names["ja"])
            assertTrue(locales.none { it.id.contains('-') }, "no language should carry a region")
            assertEquals(locales.map { it.id }.sorted(), locales.map { it.id }, "the languages are ordered by tag")
        }
    }

    @ParameterizedTest(name = "a claim restricted to some languages lists those alone on {0}")
    @EnumSource(Database::class)
    fun listsTheAllowedLanguages(database: Database) {
        withContainer(database, extraConfig = localeClaimConfig(listOf("fr-CA", "en-us"))) { sympauthy, registry ->
            val locales = listLocales(sympauthy, registry)

            assertEquals(listOf("en-US", "fr-CA"), locales.map { it.id })
            assertEquals("English (United States)", locales.first().name)
        }
    }

    /** The `locale` claim enabled with type `locale`, restricted to [allowedValues] where there are some. */
    private fun localeClaimConfig(allowedValues: List<String>? = null): Map<String, Any> = mapOf(
        "claims" to mapOf(
            "locale" to mapOf("enabled" to true, "type" to "locale") +
                (allowedValues?.let { mapOf("allowed-values" to it) } ?: emptyMap())
        ),
    )

    /** The languages of the `locale` claim, read with the state an authorization request is answered with. */
    private fun listLocales(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): List<LocaleResource> {
        val state = withFlowClient(sympauthy) { flow -> internalState(flow.get(authorizeUrl(sympauthy, registry))) }
        return withApiClient(sympauthy, state = state) { ctx ->
            checkNotNull(ctx.getBean(FlowApi::class.java).listLocales("locale").block()) {
                "the languages should answer"
            }
        }
    }
}
