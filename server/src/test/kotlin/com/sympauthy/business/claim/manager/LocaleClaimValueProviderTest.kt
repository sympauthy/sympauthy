package com.sympauthy.business.claim.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.Language
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocaleClaimValueProviderTest {

    private val provider = LocaleClaimValueProvider()

    @Test
    fun `listAvailableLocales - List the languages the claim allows`() {
        val claim = mockk<EnabledClaim> {
            every { allowedValues } returns listOf("en-US", "fr-CA")
        }

        val tags = provider.listAvailableLocales(claim).map(Language::tag)

        assertEquals(listOf("en-US", "fr-CA"), tags)
    }

    @Test
    fun `listAvailableLocales - List every ISO 639-1 language once, without a region, where the claim allows any`() {
        val claim = mockk<EnabledClaim> {
            every { allowedValues } returns null
        }

        val tags = provider.listAvailableLocales(claim).map(Language::tag)

        assertTrue(tags.containsAll(listOf("de", "en", "fr", "he")))
        // `iw` is the code ISO 639 replaced with `he`, and a value submitted as one is cleaned to the other.
        assertFalse("iw" in tags)
        assertEquals(tags.distinct(), tags)
        assertTrue(tags.all { it.length == 2 })
    }
}
