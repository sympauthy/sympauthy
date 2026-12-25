package com.sympauthy.business.provider.openidconnect

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.nimbusds.jwt.SignedJWT
import com.sympauthy.business.exception.BusinessException
import io.micronaut.http.HttpStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.text.ParseException
import java.time.LocalDateTime

class ProviderIdTokenClaimsExtractorTest {

    private val extractor = ProviderIdTokenClaimsExtractor()

    private val claimsSet = JWTClaimsSet.Builder().subject("subject").build()

    @Test
    fun `decodeClaimsWithoutValidation - Return the claims of a signed token`() {
        val idToken = SignedJWT(JWSHeader(JWSAlgorithm.HS256), claimsSet)
            .apply { sign(MACSigner(ByteArray(32))) }
            .serialize()

        val claims = extractor.decodeClaimsWithoutValidation("test-provider", idToken)

        assertEquals(mapOf("sub" to "subject"), claims)
    }

    @Test
    fun `decodeClaimsWithoutValidation - Fail the session where the token is opaque`() {
        val failure = assertThrows<BusinessException> {
            extractor.decodeClaimsWithoutValidation("test-provider", "opaque-token")
        }

        assertInvalidIdToken(failure)
    }

    @Test
    fun `decodeClaimsWithoutValidation - Fail the session where the token is unsecured`() {
        val idToken = PlainJWT(claimsSet).serialize()

        val failure = assertThrows<BusinessException> {
            extractor.decodeClaimsWithoutValidation("test-provider", idToken)
        }

        assertInvalidIdToken(failure)
    }

    @Test
    fun `decodeClaimsWithoutValidation - Fail the session where the token is encrypted`() {
        val failure = assertThrows<BusinessException> {
            extractor.decodeClaimsWithoutValidation("test-provider", "header.key.iv.ciphertext.tag")
        }

        assertInvalidIdToken(failure)
    }

    private fun assertInvalidIdToken(failure: BusinessException) {
        assertEquals("provider.openid_connect.invalid_id_token", failure.detailsId)
        assertFalse(failure.recoverable)
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
        assertEquals("test-provider", failure.values["providerId"])
        assertTrue(failure.cause is ParseException)
    }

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
