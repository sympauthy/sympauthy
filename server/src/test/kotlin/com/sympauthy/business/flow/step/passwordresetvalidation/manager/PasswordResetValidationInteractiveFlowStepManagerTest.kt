package com.sympauthy.business.flow.step.passwordresetvalidation.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.business.validationcode.model.ValidationCodeReason
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.monitoring.telemetry.manager.InMemoryMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.attributes
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.justRun
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionPasswordResetValidationManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var resetManager: InteractiveAuthFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordResetManager: InteractiveFlowSessionPasswordResetManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionPasswordResetValidationManager

    private val sessionId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val user = User(
        id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null
    )
    private val flow = mockk<InteractiveFlow>()

    private val session = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { userId } returns null
        every { steps } returns listOf(InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStep.SIGN_IN)
    }

    @BeforeEach
    fun offerTheReset() {
        justRun { resetManager.checkOffered(flow) }
    }

    private fun reset(userId: UUID? = this.userId) = InteractiveFlowSessionPasswordReset(
        sessionId = sessionId,
        login = "person@example.com",
        userId = userId,
        requestedDate = LocalDateTime.now()
    )

    private fun code(value: String, userId: UUID = this.userId, expirationDate: LocalDateTime? = null) =
        ValidationCode(
            id = UUID.randomUUID(),
            code = value,
            userId = userId,
            media = ValidationCodeMedia.EMAIL,
            reasons = listOf(ValidationCodeReason.RESET_PASSWORD),
            recipient = "proven@example.com",
            sessionId = sessionId,
            creationDate = LocalDateTime.now(),
            resendDate = null,
            expirationDate = expirationDate ?: LocalDateTime.now().plusMinutes(10)
        )

    @Test
    fun `validateCode - Signs in the account the code proves, at the moment it proved it`() = runTest {
        val authenticated = mockk<OnGoingInteractiveFlowSession>()
        val passwordReset = reset()
        val sent = code("482913")
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns passwordReset
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns listOf(sent)
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { sessionManager.setAuthenticatedUserId(session, userId) } returns authenticated
        coJustRun { oauth2Manager.setAuthenticationDate(authenticated, passwordId = null) }
        coEvery { passwordResetManager.markCodeProven(authenticated, passwordReset) } returns passwordReset
        coJustRun { validationCodeManager.revokeValidationCodes(listOf(sent)) }

        assertSame(authenticated, manager.validateCode(session, flow, "482913", observedRequestOf()))

        coVerify { userSecurityContextManager.markProven(sessionId, any()) }
        coVerify { oauth2Manager.setAuthenticationDate(authenticated, passwordId = null) }
        coVerify { passwordResetManager.markCodeProven(authenticated, passwordReset) }
        coVerify { validationCodeManager.revokeValidationCodes(listOf(sent)) }
        assertEquals(
            1,
            metrics.value(
                AUTHENTICATION_ATTEMPTS,
                attributes("method" to "password", "kind" to "reset", "outcome" to "success")
            )
        )
    }

    @Test
    fun `validateCode - Refuses a wrong code, and counts the refusal`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns
            listOf(code("482913"))

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "000000", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals(
            1,
            metrics.value(
                AUTHENTICATION_ATTEMPTS,
                attributes(
                    "method" to "password", "kind" to "reset", "outcome" to "refused",
                    "error.type" to "flow.password.reset.invalid_code"
                )
            )
        )
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
    }

    @Test
    fun `validateCode - Refuses an expired code as a wrong one`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns
            listOf(code("482913", expirationDate = LocalDateTime.now().minusMinutes(1)))

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
    }

    @Test
    fun `validateCode - Refuses any code typed for an identifier no code went to, as a wrong one`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(userId = null)

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { validationCodeManager.findCodeForReasonsDuringSession(any(), any(), any()) }
    }

    @Test
    fun `validateCode - Refuses a code sent to another account asked for earlier`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns
            listOf(code("482913", userId = UUID.randomUUID()))

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
    }

    @Test
    fun `validateCode - Proves nothing, and counts no attempt, on a session whose user is established`() = runTest {
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertSame(session, manager.validateCode(session, flow, "482913", observedRequestOf()))

        coVerify(exactly = 0) { validationCodeManager.findCodeForReasonsDuringSession(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        assertFalse(metrics.isRecorded(AUTHENTICATION_ATTEMPTS))
    }
}
