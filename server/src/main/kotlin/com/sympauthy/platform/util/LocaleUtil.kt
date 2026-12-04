package com.sympauthy.platform.util

import java.util.*
import java.util.IllformedLocaleException

/**
 * The default locale used when:
 * - the locale of the end-user cannot be determined.
 * - a translation of a message is not available in end-user locale.
 */
val DEFAULT_LOCALE = Locale.US

/**
 * Return the [Locale] contained in the [Optional] or the hardcoded default.
 */
fun Optional<Locale>.orDefault(): Locale = this.orElse(DEFAULT_LOCALE)

/**
 * Return the [Locale] [tag] builds, or null where [tag] is not well-formed by RFC 5646 §2.1, in any case and in
 * ASCII only, as [Locale.Builder.setLanguageTag] checks it. That method takes an empty [tag] as a reset rather
 * than refusing it, so an empty one answers null first.
 *
 * Well-formed is the grammar alone: `english` and `x-private` are tags, and whether one names a language is
 * the caller's to decide.
 */
fun parseLanguageTagOrNull(tag: String): Locale? {
    if (tag.isEmpty()) return null
    return try {
        Locale.Builder().setLanguageTag(tag).build()
    } catch (_: IllformedLocaleException) {
        null
    }
}
