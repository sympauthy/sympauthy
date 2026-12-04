package com.sympauthy.platform.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LocaleUtilTest {

    @Test
    fun `parseLanguageTagOrNull - Answer the locale of a well-formed tag, in any case`() {
        assertEquals("en-US", parseLanguageTagOrNull("EN-us")?.toLanguageTag())
        assertEquals("zh-Hant-TW", parseLanguageTagOrNull("zh-hant-tw")?.toLanguageTag())
    }

    @Test
    fun `parseLanguageTagOrNull - Answer a locale for a tag whose language subtag names no language`() {
        assertEquals("english", parseLanguageTagOrNull("english")?.language)
        assertEquals("x-private", parseLanguageTagOrNull("x-private")?.toLanguageTag())
    }

    @Test
    fun `parseLanguageTagOrNull - Answer null for a tag that is not well-formed`() {
        listOf("", "*", "en_US", "not a language", "fr-ça").forEach {
            assertNull(parseLanguageTagOrNull(it), "\"$it\" should not be well-formed")
        }
    }
}
