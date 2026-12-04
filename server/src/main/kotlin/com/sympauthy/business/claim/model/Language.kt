package com.sympauthy.business.claim.model

import com.sympauthy.platform.util.parseLanguageTagOrNull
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
     * The BCP 47 language tag naming this language, in its canonical form. That is more than its case:
     * `en-us` is `en-US`, and a code ISO 639 replaced is the code that replaced it, `iw` being `he`.
     */
    val tag: String get() = locale.toLanguageTag()

    companion object {
        /**
         * The [Language] [value] names, or null where it is not a BCP 47 language tag.
         *
         * A tag is read as [parseLanguageTagOrNull] reads one, and its primary language subtag has to have
         * the two or three letters of an ISO 639 code. The grammar also admits four letters, reserved, and five
         * to eight, for a registration nobody has ever made, so a tag opening with one names no language:
         * `english` is well-formed and names nothing. A tag holding only a private use subtag names none
         * either. Whether a code of the right shape is registered is not checked, so `zz` is a language.
         */
        fun parseOrNull(value: String): Language? {
            val locale = parseLanguageTagOrNull(value) ?: return null
            if (locale.language.length !in 2..3) return null
            return Language(locale)
        }
    }
}
