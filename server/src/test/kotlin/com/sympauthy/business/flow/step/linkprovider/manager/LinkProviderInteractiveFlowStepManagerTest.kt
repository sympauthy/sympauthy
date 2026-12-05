package com.sympauthy.business.flow.step.linkprovider.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.linkprovider.mapper.InteractiveFlowSessionStepLinkProviderMapper
import com.sympauthy.business.flow.step.reauthentication.manager.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.data.repository.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import io.mockk.*
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class LinkProviderInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK
    lateinit var linkProviderRepository: InteractiveFlowSessionStepLinkProviderRepository

    @MockK
    lateinit var linkProviderMapper: InteractiveFlowSessionStepLinkProviderMapper

    @MockK
    lateinit var userManager: UserManager

    @InjectMockKs
    lateinit var manager: LinkProviderInteractiveFlowStepManager

    @Test
    fun `insertLinkProviderGates - Puts the re-authentication then the link in front of every step`() =
        runTest {
            val userId = UUID.randomUUID()
            val sessionId = UUID.randomUUID()
            val user = userOf(userId)
            val session = mockk<OnGoingInteractiveFlowSession>()
            val gated = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
            coJustRun { userManager.checkPromoted(userId) }
            coEvery {
                sessionManager.prependSteps(
                    session,
                    listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
                )
            } returns gated
            coEvery { reauthenticationManager.saveReauthentication(gated, user) } returns mockk()
            coEvery { linkProviderRepository.findBySessionId(sessionId) } returns null
            coEvery { linkProviderRepository.save(any()) } returns mockk()
            every { linkProviderMapper.toInteractiveFlowSessionStepLinkProvider(any()) } returns mockk()

            assertSame(gated, manager.insertLinkProviderGates(session, user, "target-provider", "subject"))

            coVerifyOrder {
                userManager.checkPromoted(userId)
                sessionManager.prependSteps(session, any())
            }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify {
                linkProviderRepository.save(withArg {
                    assertEquals(sessionId, it.sessionId)
                    assertEquals("target-provider", it.providerId)
                    assertEquals("subject", it.subject)
                })
            }
        }

    @Test
    fun `insertLinkProviderGates - Writes nothing for an account a session is still signing up`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { userManager.checkPromoted(userId) } throws businessExceptionOf("user.not_promoted")

        assertThrows<BusinessException> {
            manager.insertLinkProviderGates(session, userOf(userId), "target-provider", "subject")
        }

        coVerify(exactly = 0) { sessionManager.prependSteps(any(), any()) }
        coVerify(exactly = 0) { reauthenticationManager.saveReauthentication(any(), any()) }
        coVerify(exactly = 0) { linkProviderRepository.save(any()) }
    }

    private fun userOf(userId: UUID) =
        User(id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null)

    @Test
    fun `withdrawLinkProviderGates - Takes out both gates, then both records`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession>()
        val withdrawn = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        coEvery {
            sessionManager.removeSteps(
                session,
                listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
            )
        } returns withdrawn
        coJustRun { reauthenticationManager.deleteReauthentication(withdrawn) }
        coEvery { linkProviderRepository.deleteBySessionIdIn(listOf(sessionId)) } returns 1

        assertSame(withdrawn, manager.withdrawLinkProviderGates(session))

        coVerifyOrder {
            sessionManager.removeSteps(session, any())
            reauthenticationManager.deleteReauthentication(withdrawn)
            linkProviderRepository.deleteBySessionIdIn(listOf(sessionId))
        }
    }
}
