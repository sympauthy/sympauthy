package com.sympauthy.business.flow.step.reauthentication.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.reauthentication.mapper.InteractiveFlowSessionStepReauthenticationMapper
import com.sympauthy.business.flow.step.reauthentication.model.InteractiveFlowSessionStepReauthentication
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.model.User
import com.sympauthy.data.model.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationEntity
import com.sympauthy.data.repository.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ReauthenticationInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var reauthenticationRepository: InteractiveFlowSessionStepReauthenticationRepository

    @MockK
    lateinit var reauthenticationMapper: InteractiveFlowSessionStepReauthenticationMapper

    @InjectMockKs
    lateinit var manager: ReauthenticationInteractiveFlowStepManager

    private val sessionId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
    private val reauthentication = InteractiveFlowSessionStepReauthentication(sessionId = sessionId, userId = userId)
    private val model = mockk<InteractiveFlowSessionStepReauthentication>()

    @Test
    fun `saveReauthentication - Names the account with no credential proven yet`() = runTest {
        val user = mockk<User> { every { id } returns userId }
        coEvery { reauthenticationRepository.save(any()) } returns mockk()
        every { reauthenticationMapper.toInteractiveFlowSessionStepReauthentication(any()) } returns model

        assertSame(model, manager.saveReauthentication(session, user))

        coVerify {
            reauthenticationRepository.save(
                match {
                    it.sessionId == sessionId && it.userId == userId && it.primaryCredentialProvenDate == null
                }
            )
        }
    }

    @Test
    fun `markAccountProven - Signs the named account in where the session has no user yet`() = runTest {
        val passwordId = UUID.randomUUID()
        val observedRequest = observedRequestOf()
        val authenticated = mockk<OnGoingInteractiveFlowSession>()
        every { session.userId } returns null
        coEvery { userSecurityContextManager.markProven(sessionId, observedRequest) } just runs
        coEvery { sessionManager.setAuthenticatedUserId(session, userId) } returns authenticated
        coEvery { authorizationManager.setAuthenticationDate(authenticated, passwordId) } just runs
        coEvery { reauthenticationRepository.update(any()) } returns mockk()

        assertSame(authenticated, manager.markAccountProven(session, reauthentication, passwordId, observedRequest))

        coVerifyOrder {
            userSecurityContextManager.markProven(sessionId, observedRequest)
            sessionManager.setAuthenticatedUserId(session, userId)
            authorizationManager.setAuthenticationDate(authenticated, passwordId)
        }
        coVerify {
            reauthenticationRepository.update(
                match<InteractiveFlowSessionStepReauthenticationEntity> {
                    it.sessionId == sessionId && it.userId == userId && it.primaryCredentialProvenDate != null
                }
            )
        }
    }

    @Test
    fun `markAccountProven - Leaves a session whose user is already fixed as it is`() = runTest {
        val observedRequest = observedRequestOf()
        every { session.userId } returns userId
        coEvery { userSecurityContextManager.markProven(sessionId, observedRequest) } just runs
        coEvery { reauthenticationRepository.update(any()) } returns mockk()

        assertSame(session, manager.markAccountProven(session, reauthentication, null, observedRequest))

        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        coVerify(exactly = 0) { authorizationManager.setAuthenticationDate(any(), any()) }
        coVerify {
            reauthenticationRepository.update(
                match<InteractiveFlowSessionStepReauthenticationEntity> { it.primaryCredentialProvenDate != null }
            )
        }
    }

    @Test
    fun `markAccountProven - Refuses a session signed in as another account, recording nothing`() = runTest {
        val observedRequest = observedRequestOf()
        every { session.userId } returns UUID.randomUUID()
        coEvery { userSecurityContextManager.markProven(sessionId, observedRequest) } just runs

        val exception = assertThrows<BusinessException> {
            manager.markAccountProven(session, reauthentication, null, observedRequest)
        }

        assertEquals("flow.reauthentication.session_user_mismatch", exception.detailsId)
        coVerify(exactly = 0) { reauthenticationRepository.update(any()) }
    }

    @Test
    fun `fetchReauthenticationOrNull - Maps the entity when present`() = runTest {
        val entity = mockk<InteractiveFlowSessionStepReauthenticationEntity>()
        coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns entity
        every { reauthenticationMapper.toInteractiveFlowSessionStepReauthentication(entity) } returns model

        assertSame(model, manager.fetchReauthenticationOrNull(session))
    }

    @Test
    fun `fetchReauthenticationOrNull - Returns null when absent`() = runTest {
        coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns null

        assertNull(manager.fetchReauthenticationOrNull(session))
    }

    @Test
    fun `markPrimaryCredentialUnproven - Takes the proof back and unsets the account it gave the session`() =
        runTest {
            val signedOut = mockk<OnGoingInteractiveFlowSession>()
            every { session.steps } returns listOf(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
                InteractiveFlowStep.SIGN_IN
            )
            every { session.userId } returns userId
            coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns mockk()
            every { reauthenticationMapper.toInteractiveFlowSessionStepReauthentication(any()) } returns
                reauthentication.copy(primaryCredentialProvenDate = LocalDateTime.now())
            coEvery { reauthenticationRepository.update(any()) } returns mockk()
            coEvery { sessionManager.unsetAuthenticatedUserId(session) } returns signedOut

            assertSame(signedOut, manager.markPrimaryCredentialUnproven(session))

            coVerify {
                reauthenticationRepository.update(
                    match<InteractiveFlowSessionStepReauthenticationEntity> {
                        it.userId == userId && it.primaryCredentialProvenDate == null
                    }
                )
            }
        }

    @Test
    fun `markPrimaryCredentialUnproven - Keeps the account a session was started for`() = runTest {
        every { session.steps } returns listOf(
            InteractiveFlowStep.CONFIRM,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER
        )
        coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns mockk()
        every { reauthenticationMapper.toInteractiveFlowSessionStepReauthentication(any()) } returns
            reauthentication.copy(primaryCredentialProvenDate = LocalDateTime.now())
        coEvery { reauthenticationRepository.update(any()) } returns mockk()

        assertSame(session, manager.markPrimaryCredentialUnproven(session))

        coVerify(exactly = 0) { sessionManager.unsetAuthenticatedUserId(any()) }
    }
}
