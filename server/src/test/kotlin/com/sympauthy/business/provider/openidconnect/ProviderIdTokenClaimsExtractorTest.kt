package com.sympauthy.business.provider.openidconnect

import com.sympauthy.business.exception.BusinessException
import io.micronaut.http.HttpStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDateTime

class ProviderIdTokenClaimsExtractorTest {

    private val extractor = ProviderIdTokenClaimsExtractor()

    @Test
    fun `extractClaims - Leave empty a string claim the token holds as a list or an object`() {
        val claims = extractor.extractClaims(
            "test-provider",
            mapOf("sub" to "subject", "email" to listOf("ada@example.com"), "name" to mapOf("given" to "Ada"))
        )

        assertNull(claims.email)
        assertNull(claims.name)
    }

    @Test
    fun `extractClaims - Leave empty a string claim the token holds with a NUL character`() {
        val claims = extractor.extractClaims(
            "test-provider",
            mapOf("sub" to "subject", "name" to "Ada\u0000Lovelace", "address" to mapOf("locality" to "\u0000London"))
        )

        assertNull(claims.name)
        assertNull(claims.locality)
    }

    @Test
    fun `extractClaims - Refuse a token whose subject is not a string`() {
        val failure = assertThrows<BusinessException> {
            extractor.extractClaims("test-provider", mapOf("sub" to listOf("subject")))
        }

        assertEquals("provider.user_info.missing_subject", failure.detailsId)
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "\t\n", "\u200B", "\uFEFF", "\u0000"])
    fun `extractClaims - Refuse a token whose subject holds nothing visible`(subject: String) {
        val failure = assertThrows<BusinessException> {
            extractor.extractClaims("test-provider", mapOf("sub" to subject))
        }

        assertEquals("provider.user_info.missing_subject", failure.detailsId)
        assertEquals("test-provider", failure.values["providerId"])
    }

    @Test
    fun `extractClaims - Refuse a token whose subject holds a NUL character beside a visible one`() {
        val failure = assertThrows<BusinessException> {
            extractor.extractClaims("test-provider", mapOf("sub" to "a\u0000b"))
        }

        assertEquals("provider.user_info.missing_subject", failure.detailsId)
        assertEquals("test-provider", failure.values["providerId"])
    }

    @Test
    fun `extractClaims - Read updated_at as seconds since the epoch`() {
        val claims = extractor.extractClaims("test-provider", mapOf("sub" to "subject", "updated_at" to 86_400L))

        assertEquals(LocalDateTime.of(1970, 1, 2, 0, 0), claims.updatedAt)
    }

    @Test
    fun `extractClaims - Drop an updated_at beyond the range of an instant`() {
        val claims = extractor.extractClaims("test-provider", mapOf("sub" to "subject", "updated_at" to 1e20))

        assertNull(claims.updatedAt)
    }

    @Test
    fun `extractClaims - Drop an updated_at that is an instant but beyond the range of a date`() {
        val claims = extractor.extractClaims(
            "test-provider",
            mapOf("sub" to "subject", "updated_at" to 31_556_889_864_403_199L)
        )

        assertNull(claims.updatedAt)
    }

    @Test
    fun `extractAuthenticationDateOrNull - Read auth_time as seconds since the epoch`() {
        assertEquals(
            LocalDateTime.of(1970, 1, 2, 0, 0),
            extractor.extractAuthenticationDateOrNull(mapOf("sub" to "subject", "auth_time" to 86_400L))
        )
    }

    @Test
    fun `extractAuthenticationDateOrNull - Read none where auth_time is absent or not a number`() {
        assertNull(extractor.extractAuthenticationDateOrNull(mapOf("sub" to "subject")))
        assertNull(extractor.extractAuthenticationDateOrNull(mapOf("sub" to "subject", "auth_time" to "yesterday")))
    }

    @Test
    fun `extractAuthenticationDateOrNull - Read none where auth_time is not after the epoch`() {
        assertNull(extractor.extractAuthenticationDateOrNull(mapOf("sub" to "subject", "auth_time" to 0L)))
        assertNull(
            extractor.extractAuthenticationDateOrNull(mapOf("sub" to "subject", "auth_time" to -40_000_000_000L))
        )
    }
}
