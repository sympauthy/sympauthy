package com.sympauthy.business.jwt

import com.sympauthy.business.key.CryptoKeysManager
import com.sympauthy.config.advanced.EnabledAdvancedConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Instant
import java.util.*

@ExtendWith(MockKExtension::class)
class JwtManagerTest {

    @MockK
    lateinit var keyManager: CryptoKeysManager

    @MockK
    lateinit var advancedConfig: EnabledAdvancedConfig

    @MockK
    lateinit var authConfig: EnabledAuthConfig

    @InjectMockKs
    lateinit var manager: JwtManager

    @Test
    fun `create - Load the key before stating the claims`() = runTest {
        val keyAlgorithm = JwtAlgorithm.ES256.keyAlgorithm
        every { advancedConfig.publicJwtAlgorithm } returns JwtAlgorithm.ES256
        every { authConfig.issuer } returns "https://auth.example.com"
        coEvery {
            keyManager.getKey(JwtManager.PUBLIC_KEY, keyAlgorithm)
        } returns keyAlgorithm.impl.generate(JwtManager.PUBLIC_KEY)

        manager.create(JwtManager.PUBLIC_KEY) {
            coVerify { keyManager.getKey(JwtManager.PUBLIC_KEY, keyAlgorithm) }
        }
    }

    @Test
    fun `decodeAndVerify - Refuse a token that does not parse`() = runTest {
        // The key is left unstubbed: reaching the assertion is proof the token was refused before it was looked up.
        val exception = assertThrows<InvalidJwtException> {
            manager.decodeAndVerify(JwtManager.PUBLIC_KEY, "not-a-jwt")
        }

        assertEquals("jwt.malformed", exception.detailsId)
    }

    @Test
    fun `decodeAndVerify - Refuse a token past its expiry`() = runTest {
        val token = createExpiredIdToken()

        val exception = assertThrows<InvalidJwtException> { manager.decodeAndVerify(JwtManager.PUBLIC_KEY, token) }

        assertEquals("jwt.expired", exception.detailsId)
    }

    @Test
    fun `decodeAndVerify - Answer a token past its expiry where acceptExpired is set`() = runTest {
        val token = createExpiredIdToken()

        val decoded = manager.decodeAndVerify(JwtManager.PUBLIC_KEY, token, acceptExpired = true)

        assertEquals("https://auth.example.com", decoded.issuer)
        assertEquals(listOf("client"), decoded.audience)
        assertEquals("grant-id", decoded.sessionId)
    }

    private suspend fun createExpiredIdToken(): String {
        val keyAlgorithm = JwtAlgorithm.ES256.keyAlgorithm
        every { advancedConfig.publicJwtAlgorithm } returns JwtAlgorithm.ES256
        every { authConfig.issuer } returns "https://auth.example.com"
        val key = keyAlgorithm.impl.generate(JwtManager.PUBLIC_KEY)
        coEvery { keyManager.getKey(JwtManager.PUBLIC_KEY, keyAlgorithm) } returns key
        return manager.create(JwtManager.PUBLIC_KEY) {
            audience(listOf("client"))
            claim("sid", "grant-id")
            expirationTime(Date.from(Instant.now().minusSeconds(60)))
        }
    }
}
