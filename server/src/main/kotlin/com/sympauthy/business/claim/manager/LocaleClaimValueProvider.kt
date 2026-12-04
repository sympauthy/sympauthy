package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.Language
import jakarta.inject.Singleton
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Singleton
class LocaleClaimValueProvider {

    /**
     * Every language ISO 639-1 gives a two-letter code to, without a region.
     *
     * The JDK lists a language whose code ISO 639 replaced under both codes, `iw` beside `he`, and reads
     * the old one as the new one, so each is listed once, under the code a value would be cleaned to. It
     * also lists `mo`, Moldavian, which ISO 639 withdrew in favour of `ro`, Romanian, and reads as a
     * language of its own, so it is left out.
     */
    private val isoLanguages: List<Language> by lazy {
        Locale.getISOLanguages()
            .filterNot { it in WITHDRAWN_ISO_LANGUAGES }
            .mapNotNull(Language::parseOrNull)
            .distinctBy(Language::tag)
    }

    /**
     * The languages each claim allows, by claim identifier. The configuration settles them, so they are read
     * once per claim until a restart.
     */
    private val allowedLanguagesByClaimId = ConcurrentHashMap<String, List<Language>>()

    /**
     * Return the [Language]s the end-user can pick for the provided [claim]: those it allows, or every
     * language ISO 639-1 gives a code to where it allows any.
     *
     * Two entries the configuration wrote apart may name one language once canonical, `iw` and `he`, and it
     * is listed once.
     */
    suspend fun listAvailableLocales(claim: EnabledClaim): List<Language> {
        val allowedValues = claim.allowedValues ?: return isoLanguages
        return allowedLanguagesByClaimId.getOrPut(claim.id) {
            allowedValues
                .mapNotNull { (it as? String)?.let(Language::parseOrNull) }
                .distinctBy(Language::tag)
        }
    }

    private companion object {
        val WITHDRAWN_ISO_LANGUAGES = setOf("mo")
    }
}
