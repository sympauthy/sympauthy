package com.sympauthy.business.flow.provider

import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderEntity
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionProviderMapperTest {

    private val mapper = InteractiveFlowSessionProviderMapper()

    @Test
    fun `toInteractiveFlowSessionProvider - map all fields`() {
        val sessionId = UUID.randomUUID()
        val nonceJti = UUID.randomUUID()
        val redirectDate = LocalDateTime.now()
        val entity = InteractiveFlowSessionProviderEntity(
            sessionId = sessionId,
            providerId = "provider",
            providerNonceJsonWebTokenId = nonceJti,
            providerCodeVerifier = "verifier",
            redirectDate = redirectDate,
        )

        val provider = mapper.toInteractiveFlowSessionProvider(entity)

        assertEquals(sessionId, provider.sessionId)
        assertEquals("provider", provider.providerId)
        assertEquals(nonceJti, provider.providerNonceJsonWebTokenId)
        assertEquals("verifier", provider.providerCodeVerifier)
        assertEquals(redirectDate, provider.redirectDate)
    }

    @Test
    fun `toInteractiveFlowSessionProvider - map when nonce jti is null`() {
        val sessionId = UUID.randomUUID()
        val entity = InteractiveFlowSessionProviderEntity(
            sessionId = sessionId,
            providerId = "provider",
            providerNonceJsonWebTokenId = null,
            providerCodeVerifier = "verifier",
            redirectDate = LocalDateTime.now(),
        )

        val provider = mapper.toInteractiveFlowSessionProvider(entity)

        assertEquals(sessionId, provider.sessionId)
        assertEquals("provider", provider.providerId)
        assertNull(provider.providerNonceJsonWebTokenId)
    }
}
