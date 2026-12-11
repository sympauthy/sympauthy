package com.sympauthy.business.flow.step.passwordreset

import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.ResetPasswordPages
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.password.HashedPassword
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordResetMessageSender
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.validationcode.ValidationCode
import com.sympauthy.business.validationcode.ValidationCodeGenerator
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.business.validationcode.ValidationCodeReason
import com.sympauthy.config.advanced.EnabledAdvancedConfig
import com.sympauthy.config.advanced.ValidationCodeConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetEntity
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetRepository
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var passwordResetRepository: InteractiveFlowSessionStepPasswordResetRepository

    @MockK
    lateinit var passwordResetMapper: InteractiveFlowSessionStepPasswordResetMapper

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK(relaxUnitFun = true)
    lateinit var messageSender: PasswordResetMessageSender

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var validationCodeGenerator: ValidationCodeGenerator

    @MockK
    lateinit var uncheckedAdvancedConfig: EnabledAdvancedConfig

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /** The real manager over the stripe table, so a test can say which row was taken before what. */
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @SpyK
    @InjectMockKs
    lateinit var manager: PasswordResetInteractiveFlowStepManager

    private val sessionId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val login = "person@example.com"
    private val address = "proven@example.com"
    private val user = User(
        id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null
    )
    private val resetSteps = listOf(
        InteractiveFlowStep.PASSWORD_RESET,
        InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
        InteractiveFlowStep.PASSWORD_RESET_CHOICE
    )

    private val flow = InteractiveFlow(
        id = "web",
        signInUri = URI.create("https://ui.example.com/sign-in"),
        collectClaimsUri = URI.create("https://ui.example.com/claims"),
        validateClaimsUri = URI.create("https://ui.example.com/claims/validate"),
        errorUri = URI.create("https://ui.example.com/error"),
        resetPassword = ResetPasswordPages(
            resetPasswordUri = URI.create("https://ui.example.com/reset"),
            validateUri = URI.create("https://ui.example.com/reset/validate"),
            chooseUri = URI.create("https://ui.example.com/reset/choose")
        )
    )

    private val session = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { userId } returns null
        every { steps } returns listOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        )
    }

    private val gated = mockk<OnGoingInteractiveFlowSession>()

    @BeforeEach
    fun offerTheReset() {
        every { messageSender.enabled } returns true
        every { uncheckedAuthConfig.passwordEnabled } returns true
        every { uncheckedAdvancedConfig.validationCode } returns ValidationCodeConfig(
            length = 6,
            resendDelay = Duration.ofMinutes(1),
            expiration = Duration.ofMinutes(15)
        )
    }

    private fun reset(
        userId: UUID? = this.userId,
        requestedDate: LocalDateTime = LocalDateTime.now()
    ) = InteractiveFlowSessionStepPasswordReset(
        sessionId = sessionId,
        login = login,
        userId = userId,
        requestedDate = requestedDate
    )

    private fun code(value: String) = ValidationCode(
        id = UUID.randomUUID(),
        code = value,
        userId = userId,
        media = ValidationCodeMedia.EMAIL,
        reasons = listOf(ValidationCodeReason.RESET_PASSWORD),
        recipient = address,
        sessionId = sessionId,
        creationDate = LocalDateTime.now(),
        resendDate = null,
        expirationDate = LocalDateTime.now().plusMinutes(10)
    )

    /** [login] resolves to [found], under the claims a value spelled like it could be. */
    private fun loginResolvesTo(found: User?, folded: Map<String, String> = mapOf("email" to login)) {
        every { collectedClaimManager.getIdentifierFoldedValuesOf(login) } returns folded
        coEvery { userManager.findByAnyIdentifierClaimValue(folded) } returns found
    }

    private fun noProviderIsEnabled() {
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
    }

    private fun expectGate() {
        coEvery { sessionManager.insertStepsBefore(session, resetSteps, InteractiveFlowStep.SIGN_IN) } returns gated
    }

    /** [onSession] is the session the reset was asked on, which records it no longer gone back to. */
    private fun reopenedStepIsCleared(onSession: OnGoingInteractiveFlowSession) {
        coEvery { sessionManager.clearReopenedStep(onSession, InteractiveFlowStep.PASSWORD_RESET) } returns onSession
    }

    private fun expectGateAndRecord(sentTo: UUID?) {
        expectGate()
        coEvery { manager.fetchPasswordResetOrNull(gated) } returns null
        coEvery { manager.savePasswordReset(gated, login, sentTo, any()) } returns reset(sentTo)
        reopenedStepIsCleared(gated)
    }

    @Test
    fun `isOffered - Offered where the flow names its pages, mail is sent and passwords sign in`() {
        assertTrue(manager.isOffered(flow))
    }

    @Test
    fun `isOffered - Not offered where the flow names no reset pages`() {
        val withoutReset = InteractiveFlow(
            id = "web",
            signInUri = flow.signInUri,
            collectClaimsUri = flow.collectClaimsUri,
            validateClaimsUri = flow.validateClaimsUri,
            errorUri = flow.errorUri
        )

        assertFalse(manager.isOffered(withoutReset))
    }

    @Test
    fun `isOffered - Not offered where this server sends no mail`() {
        every { messageSender.enabled } returns false

        assertFalse(manager.isOffered(flow))
    }

    @Test
    fun `requestCode - Sends a code to the proven address of an account holding a password`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(user)
        coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns address
        coEvery { passwordManager.hasPassword(user, includesExpired = true) } returns true
        val sent = code("482913")
        coEvery {
            validationCodeGenerator.generateValidationCode(
                user, gated, ValidationCodeMedia.EMAIL, address, listOf(ValidationCodeReason.RESET_PASSWORD)
            )
        } returns sent
        expectGateAndRecord(sentTo = userId)

        assertSame(gated, manager.requestCode(session, flow, login))

        coVerifyOrder {
            validationCodeGenerator.generateValidationCode(
                user, gated, ValidationCodeMedia.EMAIL, address, listOf(ValidationCodeReason.RESET_PASSWORD)
            )
            manager.savePasswordReset(gated, login, userId, any())
            messageSender.sendCode(address, sent)
        }
    }

    @Test
    fun `requestCode - Takes the session's lock before the gate and the reset it reads`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(user)
        coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns address
        coEvery { passwordManager.hasPassword(user, includesExpired = true) } returns true
        coEvery { validationCodeGenerator.generateValidationCode(any(), any(), any(), any(), any()) } returns code("1")
        expectGateAndRecord(sentTo = userId)

        manager.requestCode(session, flow, login)

        val stripe = LockKey.InteractiveFlowSession(sessionId).stripe
        coVerifyOrder {
            objectLockRepository.lock(stripe)
            sessionManager.insertStepsBefore(session, resetSteps, InteractiveFlowStep.SIGN_IN)
            manager.fetchPasswordResetOrNull(gated)
            manager.savePasswordReset(gated, login, userId, any())
        }
    }

    @Test
    fun `requestCode - Puts the reset's steps in front of the sign-up an invitation brought the end-user to`() =
        runTest {
            noProviderIsEnabled()
            every { session.steps } returns listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            )
            loginResolvesTo(null)
            every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns null
            coEvery {
                sessionManager.insertStepsBefore(session, resetSteps, InteractiveFlowStep.SIGN_UP)
            } returns gated
            coEvery { manager.fetchPasswordResetOrNull(gated) } returns null
            coEvery { manager.savePasswordReset(gated, login, null, any()) } returns reset(null)
            reopenedStepIsCleared(gated)

            assertSame(gated, manager.requestCode(session, flow, login))
        }

    @Test
    fun `requestCode - Sends nothing where the reset could not be recorded`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(user)
        coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns address
        coEvery { passwordManager.hasPassword(user, includesExpired = true) } returns true
        coEvery {
            validationCodeGenerator.generateValidationCode(any(), any(), any(), any(), any())
        } returns code("482913")
        expectGate()
        coEvery { manager.fetchPasswordResetOrNull(gated) } returns null
        coEvery { manager.savePasswordReset(gated, login, userId, any()) } throws IllegalStateException()

        assertThrows<IllegalStateException> { manager.requestCode(session, flow, login) }

        coVerify(exactly = 0) { messageSender.sendCode(any(), any()) }
    }

    @Test
    fun `requestCode - Tells an email address no account uses, as an account would hold it`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(null)
        every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns "cleaned@example.com"
        expectGateAndRecord(sentTo = null)

        manager.requestCode(session, flow, login)

        coVerify { messageSender.sendNoAccount("cleaned@example.com") }
        coVerify { manager.savePasswordReset(gated, login, null, any()) }
    }

    @Test
    fun `requestCode - Sends nothing for a username no account holds`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(null, folded = mapOf("preferred_username" to login))
        every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns null
        expectGateAndRecord(sentTo = null)

        manager.requestCode(session, flow, login)

        coVerify(exactly = 0) { messageSender.sendNoAccount(any()) }
        coVerify { manager.savePasswordReset(gated, login, null, any()) }
    }

    @Test
    fun `requestCode - Tells an account with no password which providers it signs in with`() = runTest {
        loginResolvesTo(user)
        coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns address
        coEvery { passwordManager.hasPassword(user, includesExpired = true) } returns false
        coEvery { providerClaimsManager.findByUserId(userId) } returns listOf(
            mockk<ProviderUserInfo> { every { providerId } returns "google" }
        )
        coEvery { providerManager.listEnabledProviders() } returns listOf(
            mockk<EnabledProvider> { every { id } returns "google"; every { name } returns "Google" },
            mockk<EnabledProvider> { every { id } returns "discord"; every { name } returns "Discord" }
        )
        expectGateAndRecord(sentTo = null)

        manager.requestCode(session, flow, login)

        coVerify { messageSender.sendNoPassword(address, listOf("Google")) }
        coVerify(exactly = 0) { validationCodeGenerator.generateValidationCode(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `requestCode - Sends nothing to an account whose address is not proven`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(user)
        coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns null
        expectGateAndRecord(sentTo = null)

        manager.requestCode(session, flow, login)

        coVerify(exactly = 0) { messageSender.sendCode(any(), any()) }
        coVerify(exactly = 0) { messageSender.sendNoPassword(any(), any()) }
    }

    @Test
    fun `requestCode - Sends nothing to a disabled account`() = runTest {
        noProviderIsEnabled()
        loginResolvesTo(user.copy(status = UserStatus.DISABLED))
        expectGateAndRecord(sentTo = null)

        manager.requestCode(session, flow, login)

        coVerify(exactly = 0) { messageSender.sendCode(any(), any()) }
        coVerify(exactly = 0) { collectedClaimManager.findVerifiedEmailOrNull(any()) }
    }

    @Test
    fun `requestCode - Puts the reset's steps in front of the sign-in only once`() = runTest {
        noProviderIsEnabled()
        every { session.steps } returns resetSteps + listOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        )
        loginResolvesTo(null)
        every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns null
        coEvery { manager.fetchPasswordResetOrNull(session) } returns null
        coEvery { manager.savePasswordReset(session, login, null, any()) } returns reset(null)
        reopenedStepIsCleared(session)

        assertSame(session, manager.requestCode(session, flow, login))

        coVerify(exactly = 0) { sessionManager.insertStepsBefore(any(), any(), any()) }
    }

    @Test
    fun `requestCode - Sends nothing, and keeps the reset, where the same identifier is asked again too soon`() =
        runTest {
            noProviderIsEnabled()
            expectGate()
            coEvery { manager.fetchPasswordResetOrNull(gated) } returns reset()
            reopenedStepIsCleared(gated)

            assertSame(gated, manager.requestCode(session, flow, login))

            coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
            coVerify(exactly = 0) { validationCodeGenerator.generateValidationCode(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { messageSender.sendCode(any(), any()) }
        }

    @Test
    fun `requestCode - Sends nothing to another identifier asked too soon, and records it for the resend`() =
        runTest {
            noProviderIsEnabled()
            val requestedDate = LocalDateTime.now().minusSeconds(10)
            expectGate()
            coEvery { manager.fetchPasswordResetOrNull(gated) } returns
                reset(requestedDate = requestedDate).copy(login = "earlier@example.com")
            coEvery { manager.savePasswordReset(gated, login, null, requestedDate) } returns reset(null)
            reopenedStepIsCleared(gated)

            manager.requestCode(session, flow, login)

            coVerify(exactly = 1) { manager.savePasswordReset(gated, login, null, requestedDate) }
            coVerify(exactly = 0) { messageSender.sendNoAccount(any()) }
            coVerify(exactly = 0) { collectedClaimManager.getIdentifierFoldedValuesOf(any()) }
        }

    @Test
    fun `requestCode - Refuses a blank login`() = runTest {
        noProviderIsEnabled()
        val exception = assertThrows<BusinessException> { manager.requestCode(session, flow, " ") }

        assertEquals("flow.password.reset.missing_login", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `requestCode - Fails a flow that offers no reset`() = runTest {
        every { messageSender.enabled } returns false

        val exception = assertThrows<BusinessException> { manager.requestCode(session, flow, login) }

        assertEquals("flow.password.reset.disabled", exception.detailsId)
        assertFalse(exception.recoverable)
    }

    @Test
    fun `requestCode - Leaves a session whose user is established unchanged`() = runTest {
        noProviderIsEnabled()
        every { session.userId } returns userId

        assertSame(session, manager.requestCode(session, flow, login))

        coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
    }

    @Test
    fun `requestCode - Leaves a session carrying neither a sign-in nor a sign-up unchanged`() = runTest {
        noProviderIsEnabled()
        every { session.steps } returns listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)

        assertSame(session, manager.requestCode(session, flow, login))

        coVerify(exactly = 0) { sessionManager.insertStepsBefore(any(), any(), any()) }
        coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
    }

    @Test
    fun `requestCode - Starts no reset while a re-authentication names the account`() = runTest {
        noProviderIsEnabled()
        every { session.steps } returns listOf(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER,
            InteractiveFlowStep.SIGN_IN
        )

        assertSame(session, manager.requestCode(session, flow, login))

        coVerify(exactly = 0) { sessionManager.insertStepsBefore(any(), any(), any()) }
        coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
    }

    @Test
    fun `resendCode - Asks for nothing before the resend delay has passed`() = runTest {
        noProviderIsEnabled()
        coEvery { manager.fetchCarriedPasswordResetOrNull(session) } returns reset()

        val result = manager.resendCode(session, flow)

        assertFalse(result.resent)
        coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
    }

    @Test
    fun `resendCode - Reads the reset it asks again for under the session's lock`() = runTest {
        noProviderIsEnabled()
        coEvery { manager.fetchCarriedPasswordResetOrNull(session) } returns
            reset(userId = null, requestedDate = LocalDateTime.now().minusMinutes(2))
        loginResolvesTo(null)
        every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns login
        coEvery { manager.savePasswordReset(session, login, null, any()) } returns reset(userId = null)

        manager.resendCode(session, flow)

        val stripe = LockKey.InteractiveFlowSession(sessionId).stripe
        coVerifyOrder {
            objectLockRepository.lock(stripe)
            manager.fetchCarriedPasswordResetOrNull(session)
            manager.savePasswordReset(session, login, null, any())
        }
    }

    @Test
    fun `resendCode - Asks for nothing once the session signed in otherwise`() = runTest {
        noProviderIsEnabled()
        every { session.userId } returns userId
        coEvery { manager.fetchCarriedPasswordResetOrNull(session) } returns
            reset(requestedDate = LocalDateTime.now().minusMinutes(2))

        val result = manager.resendCode(session, flow)

        assertFalse(result.resent)
        coVerify(exactly = 0) { manager.savePasswordReset(any(), any(), any(), any()) }
    }

    @Test
    fun `resendCode - Asks again once the resend delay has passed, whoever holds the login`() = runTest {
        noProviderIsEnabled()
        coEvery { manager.fetchCarriedPasswordResetOrNull(session) } returns
            reset(userId = null, requestedDate = LocalDateTime.now().minusMinutes(2))
        loginResolvesTo(null)
        every { collectedClaimManager.getIdentifierCleanedValueOrNull("email", login) } returns login
        coEvery { manager.savePasswordReset(session, login, null, any()) } returns reset(userId = null)

        val result = manager.resendCode(session, flow)

        assertTrue(result.resent)
        coVerifyOrder {
            manager.savePasswordReset(session, login, null, any())
            messageSender.sendNoAccount(login)
        }
    }

    @Test
    fun `withdrawReset - Signs the account the code proved out, takes the steps out, and keeps the wait`() = runTest {
        val signedIn = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns this@PasswordResetInteractiveFlowStepManagerTest.userId
        }
        val unset = mockk<OnGoingInteractiveFlowSession>()
        val signedOut = mockk<OnGoingInteractiveFlowSession>()
        val withdrawn = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        val requestedDate = LocalDateTime.now().minusSeconds(30)
        coEvery { manager.fetchPasswordResetOrNull(signedIn) } returns reset(requestedDate = requestedDate).copy(
            codeProvenDate = LocalDateTime.now(),
            newPassword = HashedPassword(byteArrayOf(1), byteArrayOf(2)),
            passwordChosenDate = LocalDateTime.now()
        )
        coEvery { sessionManager.unsetAuthenticatedUserId(signedIn) } returns unset
        coEvery { mfaManager.withdrawSecondFactor(unset) } returns signedOut
        coEvery { sessionManager.removeSteps(signedOut, resetSteps) } returns withdrawn
        coEvery { passwordResetRepository.update(any()) } returns mockk()

        assertSame(withdrawn, manager.withdrawReset(signedIn))

        coVerify {
            passwordResetRepository.update(
                match<InteractiveFlowSessionStepPasswordResetEntity> {
                    it.login == login && it.userId == userId && it.requestedDate == requestedDate &&
                        it.codeProvenDate == null && it.passwordChosenDate == null && it.hashedPassword.isEmpty()
                }
            )
        }
    }

    @Test
    fun `withdrawReset - Leaves the session's account where no code proved it`() = runTest {
        val withdrawn = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        coEvery { manager.fetchPasswordResetOrNull(session) } returns reset()
        coEvery { sessionManager.removeSteps(session, resetSteps) } returns withdrawn
        coEvery { passwordResetRepository.update(any()) } returns mockk()

        assertSame(withdrawn, manager.withdrawReset(session))

        coVerify(exactly = 0) { sessionManager.unsetAuthenticatedUserId(any()) }
    }

    @Test
    fun `isAccountProvenByCode - Answers true where a code proved the account the session holds`() = runTest {
        every { session.userId } returns userId
        coEvery { manager.fetchPasswordResetOrNull(session) } returns
            reset().copy(codeProvenDate = LocalDateTime.now())

        assertTrue(manager.isAccountProvenByCode(session))
    }

    @Test
    fun `isAccountProvenByCode - Answers false where a code proved another account than the session holds`() =
        runTest {
            every { session.userId } returns UUID.randomUUID()
            coEvery { manager.fetchPasswordResetOrNull(session) } returns
                reset().copy(codeProvenDate = LocalDateTime.now())

            assertFalse(manager.isAccountProvenByCode(session))
        }

    @Test
    fun `isAccountProvenByCode - Answers false where no code proved the account`() = runTest {
        coEvery { manager.fetchPasswordResetOrNull(session) } returns reset()

        assertFalse(manager.isAccountProvenByCode(session))
    }

    @Test
    fun `isAccountProvenByCode - Answers false where the session carries no reset`() = runTest {
        coEvery { manager.fetchPasswordResetOrNull(session) } returns null

        assertFalse(manager.isAccountProvenByCode(session))
    }

    @Test
    fun `dropChosenPassword - Drops the password and keeps what the code proved`() = runTest {
        val provenDate = LocalDateTime.now()
        every { session.id } returns sessionId
        coEvery { manager.fetchPasswordResetOrNull(session) } returns reset().copy(
            codeProvenDate = provenDate,
            newPassword = HashedPassword(byteArrayOf(1), byteArrayOf(2)),
            passwordChosenDate = LocalDateTime.now()
        )
        coEvery { passwordResetRepository.update(any()) } returns mockk()

        manager.dropChosenPassword(session)

        coVerify {
            passwordResetRepository.update(
                match<InteractiveFlowSessionStepPasswordResetEntity> {
                    it.codeProvenDate == provenDate && it.passwordChosenDate == null && it.hashedPassword.isEmpty()
                }
            )
        }
    }

    @Test
    fun `fetchCarriedPasswordResetOrNull - Answers no reset the session has withdrawn`() = runTest {
        assertNull(manager.fetchCarriedPasswordResetOrNull(session))
        coVerify(exactly = 0) { passwordResetRepository.findBySessionId(any()) }
    }
}
