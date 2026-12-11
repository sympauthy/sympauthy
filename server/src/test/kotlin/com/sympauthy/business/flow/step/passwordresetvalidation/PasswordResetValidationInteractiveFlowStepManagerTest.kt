package com.sympauthy.business.flow.step.passwordresetvalidation

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.validationcode.ValidationCode
import com.sympauthy.business.validationcode.ValidationCodeManager
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.business.validationcode.ValidationCodeReason
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.telemetry.InMemoryMetrics
import com.sympauthy.platform.telemetry.attributes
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
class PasswordResetValidationInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var manager: PasswordResetValidationInteractiveFlowStepManager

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
        justRun { passwordResetManager.checkOffered(flow) }
    }

    private fun reset(userId: UUID? = this.userId) = InteractiveFlowSessionStepPasswordReset(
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
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns passwordReset
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns listOf(sent)
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { sessionManager.setAuthenticatedUserId(session, userId) } returns authenticated
        coJustRun { authorizationManager.setAuthenticationDate(authenticated, passwordId = null) }
        coEvery { passwordResetManager.markCodeProven(authenticated, passwordReset) } returns passwordReset
        coJustRun { validationCodeManager.revokeValidationCodes(listOf(sent)) }

        assertSame(authenticated, manager.validateCode(session, flow, "482913", observedRequestOf()))

        coVerify { userSecurityContextManager.markProven(sessionId, any()) }
        coVerify { authorizationManager.setAuthenticationDate(authenticated, passwordId = null) }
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
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()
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
        coVerify { auditManager.recordFailedPasswordReset(userId, AuditFailure.INVALID_CREDENTIALS) }
    }

    @Test
    fun `validateCode - Refuses an expired code as a wrong one`() = runTest {
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns
            listOf(code("482913", expirationDate = LocalDateTime.now().minusMinutes(1)))

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { auditManager.recordFailedPasswordReset(any(), any()) }
    }

    @Test
    fun `validateCode - Refuses a blank code, recording no failed reset`() = runTest {
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()

        assertThrows<BusinessException> {
            manager.validateCode(session, flow, " ", observedRequestOf())
        }

        coVerify(exactly = 0) { auditManager.recordFailedPasswordReset(any(), any()) }
    }

    @Test
    fun `validateCode - Refuses the code of an account no longer enabled, recorded as refused for it`() = runTest {
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()
        coEvery { validationCodeManager.findCodeForReasonsDuringSession(session, any(), true) } returns
            listOf(code("482913"))
        coEvery { userManager.findByIdOrNull(userId) } returns user.copy(status = UserStatus.DISABLED)

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
        coVerify { auditManager.recordFailedPasswordReset(userId, AuditFailure.ACCOUNT_DISABLED) }
    }

    @Test
    fun `validateCode - Refuses any code typed for an identifier no code went to, as a wrong one`() = runTest {
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset(userId = null)

        val exception = assertThrows<BusinessException> {
            manager.validateCode(session, flow, "482913", observedRequestOf())
        }

        assertEquals("flow.password.reset.invalid_code", exception.detailsId)
        coVerify(exactly = 0) { validationCodeManager.findCodeForReasonsDuringSession(any(), any(), any()) }
    }

    @Test
    fun `validateCode - Refuses a code sent to another account asked for earlier`() = runTest {
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()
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
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset()

        assertSame(session, manager.validateCode(session, flow, "482913", observedRequestOf()))

        coVerify(exactly = 0) { validationCodeManager.findCodeForReasonsDuringSession(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        assertFalse(metrics.isRecorded(AUTHENTICATION_ATTEMPTS))
    }
}
