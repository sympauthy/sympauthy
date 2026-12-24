package com.sympauthy.business.flow.provider

import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderEntity
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionProviderManagerTest {

    @MockK
    lateinit var jwtManager: JwtManager

    @MockK
    lateinit var providerRepository: InteractiveFlowSessionProviderRepository

    @MockK
    lateinit var providerMapper: InteractiveFlowSessionProviderMapper

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionProviderManager

    private val sessionId = UUID.randomUUID()

    private val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }

    @Test
    fun `setProvider - Record the provider and the moment the person is sent to it`() = runTest {
        val saved = slot<InteractiveFlowSessionProviderEntity>()
        coEvery { providerRepository.findBySessionId(sessionId) } returns null
        coEvery { providerRepository.save(capture(saved)) } answers { saved.captured }

        val before = LocalDateTime.now()
        manager.setProvider(session, "provider")

        assertEquals("provider", saved.captured.providerId)
        assertFalse(saved.captured.redirectDate.isBefore(before))
        assertFalse(saved.captured.redirectDate.isAfter(LocalDateTime.now()))
    }

    @Test
    fun `setProvider - Move the moment the person is sent to the provider they switch to`() = runTest {
        val earlier = LocalDateTime.now().minusMinutes(10)
        val updated = slot<InteractiveFlowSessionProviderEntity>()
        coEvery { providerRepository.findBySessionId(sessionId) } returns
            InteractiveFlowSessionProviderEntity(sessionId = sessionId, providerId = "first", redirectDate = earlier)
        coEvery { providerRepository.update(capture(updated)) } answers { updated.captured }

        val before = LocalDateTime.now()
        manager.setProvider(session, "second")

        assertEquals("second", updated.captured.providerId)
        assertFalse(updated.captured.redirectDate.isBefore(before))
    }
}
