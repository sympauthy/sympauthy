package com.sympauthy.business.jwt

import com.nimbusds.jose.JWSAlgorithm
import com.sympauthy.business.exception.assertThrowsLocalizedException
import com.sympauthy.business.key.CryptoKeys
import com.sympauthy.business.key.RSAKeyImpl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class JwtAlgorithmTest {

    private val generated = RSAKeyImpl().generate("signing")

    @Test
    fun `initializeWithKeys - Refuse a key with no public key as a key that will not load`() {
        val keys = CryptoKeys(
            name = generated.name,
            algorithm = generated.algorithm,
            publicKey = null,
            publicKeyFormat = null,
            privateKey = generated.privateKey,
            privateKeyFormat = generated.privateKeyFormat
        )

        val exception = assertThrowsLocalizedException("jwt.invalid_key") {
            RSAAlgorithmImpl(JWSAlgorithm.RS256).initializeWithKeys(keys)
        }

        assertEquals(mapOf("name" to "signing"), exception.values)
    }

    @Test
    fun `initializeWithKeys - Refuse a key in an unsupported format as a key that will not load`() {
        val keys = CryptoKeys(
            name = generated.name,
            algorithm = generated.algorithm,
            publicKey = generated.publicKey,
            publicKeyFormat = generated.publicKeyFormat,
            privateKey = generated.privateKey,
            privateKeyFormat = "RAW"
        )

        assertThrowsLocalizedException("jwt.invalid_key") {
            RSAAlgorithmImpl(JWSAlgorithm.RS256).initializeWithKeys(keys)
        }
    }
}
