package com.sympauthy.business.flow.type.mfaenrollment.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class MfaEnrollmentInteractiveFlowTypeManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var confirmManager: InteractiveFlowSessionConfirmManager

    @MockK
    lateinit var userManager: UserManager

    @InjectMockKs
    lateinit var manager: MfaEnrollmentInteractiveFlowTypeManager

    private val userId = UUID.randomUUID()
    private val user =
        User(id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null)
    private val clientId = "client-x"
    private val returnUri = URI.create("https://client.example.com/enrolled")

    @Test
    @Suppress("MaxLineLength")
    fun `startMfaEnrollmentSession - Creates a PLAIN session with the return URI and state, and sets the user`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        val flow = mockk<AuthorizationFlow>()
        val newSession = mockk<OnGoingInteractiveFlowSession>()
        val withUser = mockk<OnGoingInteractiveFlowSession>()
        coEvery {
            sessionManager.newSession(
                flowType = InteractiveFlowType.MFA_ENROLLMENT,
                steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
                initiatingClientId = clientId,
                flow = flow,
                handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN, "xyz"),
            )
        } returns newSession
        coEvery { sessionManager.setAuthenticatedUserId(newSession, userId) } returns withUser
        coEvery {
            confirmManager.setConfirm(withUser, ConfirmActionType.ENROLL_MFA, clientId)
        } returns mockk()

        val result = manager.startMfaEnrollmentSession(user, returnUri, "xyz", flow, clientId)

        assertSame(withUser, result)
        coVerify { confirmManager.setConfirm(withUser, ConfirmActionType.ENROLL_MFA, clientId) }
    }

    @Test
    fun `startMfaEnrollmentSession - Passes a null return state through when none is provided`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        val flow = mockk<AuthorizationFlow>()
        val newSession = mockk<OnGoingInteractiveFlowSession>()
        val withUser = mockk<OnGoingInteractiveFlowSession>()
        coEvery {
            sessionManager.newSession(
                flowType = InteractiveFlowType.MFA_ENROLLMENT,
                steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
                initiatingClientId = clientId,
                flow = flow,
                handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN),
            )
        } returns newSession
        coEvery { sessionManager.setAuthenticatedUserId(newSession, userId) } returns withUser
        coEvery {
            confirmManager.setConfirm(withUser, ConfirmActionType.ENROLL_MFA, clientId)
        } returns mockk()

        val result = manager.startMfaEnrollmentSession(user, returnUri, null, flow, clientId)

        assertSame(withUser, result)
    }

    @Test
    fun `startMfaEnrollmentSession - Refuses an account a sign-up has not finished`() = runTest {
        val refusal = mockk<BusinessException>()
        coEvery { userManager.checkPromoted(user.id) } throws refusal

        assertSame(
            refusal,
            assertThrows<BusinessException> {
                manager.startMfaEnrollmentSession(user, returnUri, null, mockk(), clientId)
            },
        )

        coVerify(exactly = 0) { sessionManager.newSession(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `startMfaEnrollmentSession - Stores a null client id on the confirm record for an admin-initiated enrollment`() =
        runTest {
            coJustRun { userManager.checkPromoted(user.id) }
            val flow = mockk<AuthorizationFlow>()
            val newSession = mockk<OnGoingInteractiveFlowSession>()
            val withUser = mockk<OnGoingInteractiveFlowSession>()
            coEvery {
                sessionManager.newSession(
                    flowType = InteractiveFlowType.MFA_ENROLLMENT,
                    steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
                    initiatingClientId = null,
                    flow = flow,
                    handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN),
                )
            } returns newSession
            coEvery { sessionManager.setAuthenticatedUserId(newSession, userId) } returns withUser
            // Admin-initiated: the confirm record must carry a null client id (rendered as "an administrator").
            coEvery {
                confirmManager.setConfirm(withUser, ConfirmActionType.ENROLL_MFA, null)
            } returns mockk()

            val result = manager.startMfaEnrollmentSession(user, returnUri, null, flow, initiatingClientId = null)

            assertSame(withUser, result)
        }
}
