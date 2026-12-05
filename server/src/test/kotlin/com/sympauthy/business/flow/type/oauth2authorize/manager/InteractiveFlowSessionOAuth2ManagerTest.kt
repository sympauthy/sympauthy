package com.sympauthy.business.flow.type.oauth2authorize.manager

import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.mapper.InteractiveFlowSessionOAuth2Mapper
import com.sympauthy.data.model.InteractiveFlowSessionOAuth2Entity
import com.sympauthy.data.repository.InteractiveFlowSessionOAuth2Repository
import io.mockk.CapturingSlot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionOAuth2ManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var oauth2Repository: InteractiveFlowSessionOAuth2Repository

    @MockK
    lateinit var oauth2Mapper: InteractiveFlowSessionOAuth2Mapper

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionOAuth2Manager

    @Test
    fun `startOAuth2Session - Starts an authorization with the sign-in, the claims and their validation`() = runTest {
        val steps = stubNewSession()

        manager.startOAuth2Session()

        assertEquals(
            listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION),
            steps.captured
        )
    }

    @Test
    fun `startOAuth2Session - Starts with the sign-up where an invitation brought the end-user`() = runTest {
        val steps = stubNewSession()

        manager.startOAuth2Session(invitationId = UUID.randomUUID())

        assertEquals(
            listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION),
            steps.captured
        )
    }

    @Test
    fun `setAuthenticationDate - Write the moment the credential was proven`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        val passwordId = UUID.randomUUID()
        val written = slot<LocalDateTime>()
        coEvery {
            oauth2Repository.updateAuthenticationDate(sessionId, capture(written), passwordId)
        } returns 1

        val before = LocalDateTime.now()
        manager.setAuthenticationDate(session, passwordId)

        assertTrue(written.isCaptured)
        assertFalse(written.captured.isBefore(before.minus(TOLERANCE)))
        assertFalse(written.captured.isAfter(LocalDateTime.now().plus(TOLERANCE)))
    }

    @Test
    fun `setAuthenticationDate - Refuse a write that moved no row`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updateAuthenticationDate(sessionId, any(), null) } returns 0

        val exception = assertThrows<BusinessException> { manager.setAuthenticationDate(session, null) }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    @Test
    fun `setAuthenticationDate - Refuse a session serving no authorization`() = runTest {
        // The id is left unstubbed: a session serving no authorization must be refused before anything
        // reaches for its record.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { flowType } returns InteractiveFlowType.LINK_PROVIDER
        }

        val exception = assertThrows<BusinessException> { manager.setAuthenticationDate(session, null) }

        assertEquals("auth.interactive_flow_session.oauth2.wrong_type", exception.detailsId)
        coVerify(exactly = 0) { oauth2Repository.updateAuthenticationDate(any(), any(), any()) }
    }

    @Test
    fun `setPasswordId - Write the password the proven credential turned out to be`() = runTest {
        val sessionId = UUID.randomUUID()
        val passwordId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updatePasswordId(sessionId, passwordId) } returns 1

        manager.setPasswordId(session, passwordId)

        coVerify { oauth2Repository.updatePasswordId(sessionId, passwordId) }
    }

    @Test
    fun `setPasswordId - Refuse a write that moved no row`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updatePasswordId(sessionId, any()) } returns 0

        val exception = assertThrows<BusinessException> { manager.setPasswordId(session, UUID.randomUUID()) }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    /**
     * Stub starting the session and writing its record, and capture the steps the session is started with.
     */
    private fun stubNewSession(): CapturingSlot<List<InteractiveFlowStep>> {
        val steps = slot<List<InteractiveFlowStep>>()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns UUID.randomUUID()
        }
        coEvery {
            sessionManager.newSession(
                InteractiveFlowType.OAUTH2_AUTHORIZE, capture(steps), any(), any(), any(), any(), any()
            )
        } returns session
        coEvery { oauth2Repository.save(any<InteractiveFlowSessionOAuth2Entity>()) } answers { firstArg() }
        return steps
    }

    private companion object {
        /**
         * The clock moves between the assertion's own reading and the manager's, and on a slow runner it
         * moves further than a millisecond.
         */
        val TOLERANCE: Duration = Duration.ofSeconds(5)
    }
}
