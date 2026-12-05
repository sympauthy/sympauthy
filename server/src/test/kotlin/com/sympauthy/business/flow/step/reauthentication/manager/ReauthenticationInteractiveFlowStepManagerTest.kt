package com.sympauthy.business.flow.step.reauthentication.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.reauthentication.mapper.InteractiveFlowSessionReauthenticationMapper
import com.sympauthy.business.flow.step.reauthentication.model.InteractiveFlowSessionReauthentication
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.model.User
import com.sympauthy.data.model.InteractiveFlowSessionReauthenticationEntity
import com.sympauthy.data.repository.InteractiveFlowSessionReauthenticationRepository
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
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionReauthenticationManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var reauthenticationRepository: InteractiveFlowSessionReauthenticationRepository

    @MockK
    lateinit var reauthenticationMapper: InteractiveFlowSessionReauthenticationMapper

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionReauthenticationManager

    private val sessionId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
    private val reauthentication = InteractiveFlowSessionReauthentication(sessionId = sessionId, userId = userId)
    private val model = mockk<InteractiveFlowSessionReauthentication>()

    @Test
    fun `saveReauthentication - Names the account with no credential proven yet`() = runTest {
        val user = mockk<User> { every { id } returns userId }
        coEvery { reauthenticationRepository.save(any()) } returns mockk()
        every { reauthenticationMapper.toInteractiveFlowSessionReauthentication(any()) } returns model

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
        coEvery { oauth2Manager.setAuthenticationDate(authenticated, passwordId) } just runs
        coEvery { reauthenticationRepository.update(any()) } returns mockk()

        assertSame(authenticated, manager.markAccountProven(session, reauthentication, passwordId, observedRequest))

        coVerifyOrder {
            userSecurityContextManager.markProven(sessionId, observedRequest)
            sessionManager.setAuthenticatedUserId(session, userId)
            oauth2Manager.setAuthenticationDate(authenticated, passwordId)
        }
        coVerify {
            reauthenticationRepository.update(
                match<InteractiveFlowSessionReauthenticationEntity> {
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
        coVerify(exactly = 0) { oauth2Manager.setAuthenticationDate(any(), any()) }
        coVerify {
            reauthenticationRepository.update(
                match<InteractiveFlowSessionReauthenticationEntity> { it.primaryCredentialProvenDate != null }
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
        val entity = mockk<InteractiveFlowSessionReauthenticationEntity>()
        coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns entity
        every { reauthenticationMapper.toInteractiveFlowSessionReauthentication(entity) } returns model

        assertSame(model, manager.fetchReauthenticationOrNull(session))
    }

    @Test
    fun `fetchReauthenticationOrNull - Returns null when absent`() = runTest {
        coEvery { reauthenticationRepository.findBySessionId(sessionId) } returns null

        assertNull(manager.fetchReauthenticationOrNull(session))
    }
}
