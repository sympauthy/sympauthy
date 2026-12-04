package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.Language
import jakarta.inject.Singleton
import java.util.Locale

@Singleton
class LocaleClaimValueProvider {

    /**
     * Every language ISO 639-1 gives a two-letter code to, without a region.
     *
     * The JDK lists a language whose code ISO 639 replaced under both codes, `iw` beside `he`, and reads
     * the old one as the new one, so each is listed once, under the code a value would be cleaned to.
     */
    private val isoLanguages: List<Language> by lazy {
        Locale.getISOLanguages()
            .mapNotNull(Language::parseOrNull)
            .distinctBy(Language::tag)
    }

    /**
     * Return the [Language]s the end-user can pick for the provided [claim]: those it allows, or every
     * language ISO 639-1 gives a code to where it allows any.
     */
    fun listAvailableLocales(claim: EnabledClaim): List<Language> {
        return claim.allowedValues
            ?.mapNotNull { (it as? String)?.let(Language::parseOrNull) }
            ?: isoLanguages
    }
}
