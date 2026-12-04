package com.sympauthy.business.claim.model

import java.util.IllformedLocaleException
import java.util.Locale

/**
 * A language a person may prefer, as a claim of type [ClaimDataType.LOCALE] holds it.
 */
data class Language(
    /**
     * The language, carrying every subtag of the tag it was parsed from.
     */
    val locale: Locale
) {
    /**
     * The BCP 47 language tag naming this language, in its canonical case: `en-US`, never `en-us`.
     */
    val tag: String get() = locale.toLanguageTag()

    companion object {
        /**
         * The [Language] [value] names, or null where it is not a BCP 47 language tag.
         *
         * A tag is read as RFC 5646 §2.1 spells one, in any case, and its primary language subtag has to
         * be the two or three letters of an ISO 639 code. The grammar also admits four letters, reserved,
         * and five to eight, for a registration nobody has ever made, so a tag opening with one names no
         * language: `english` is well-formed and names nothing. A tag holding only a private use subtag
         * names none either.
         */
        fun parseOrNull(value: String): Language? {
            // Locale.Builder takes an empty tag as a reset rather than refusing it.
            if (value.isEmpty()) return null
            val locale = try {
                Locale.Builder().setLanguageTag(value).build()
            } catch (_: IllformedLocaleException) {
                return null
            }
            if (locale.language.length !in 2..3) return null
            return Language(locale)
        }
    }
}
