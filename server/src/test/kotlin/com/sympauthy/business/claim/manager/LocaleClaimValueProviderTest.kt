package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.Language
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocaleClaimValueProviderTest {

    private val provider = LocaleClaimValueProvider()

    private fun claimAllowing(allowedValues: List<Any>?): EnabledClaim = mockk {
        every { id } returns "locale"
        every { this@mockk.allowedValues } returns allowedValues
    }

    @Test
    fun `listAvailableLocales - List the languages the claim allows`() = runTest {
        val tags = provider.listAvailableLocales(claimAllowing(listOf("en-US", "fr-CA"))).map(Language::tag)

        assertEquals(listOf("en-US", "fr-CA"), tags)
    }

    @Test
    fun `listAvailableLocales - List once a language the claim allows under two codes`() = runTest {
        val tags = provider.listAvailableLocales(claimAllowing(listOf("he", "iw", "fr"))).map(Language::tag)

        assertEquals(listOf("he", "fr"), tags)
    }

    @Test
    fun `listAvailableLocales - List every ISO 639-1 language once, without a region, where the claim allows any`() =
        runTest {
            val tags = provider.listAvailableLocales(claimAllowing(null)).map(Language::tag)

            assertTrue(tags.containsAll(listOf("de", "en", "fr", "he", "ro")))
            // `iw` is the code ISO 639 replaced with `he`, and a value submitted as one is cleaned to the other.
            assertFalse("iw" in tags)
            assertFalse("mo" in tags)
            assertEquals(tags.distinct(), tags)
            assertTrue(tags.all { it.length == 2 })
        }
}
