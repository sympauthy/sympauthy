package com.sympauthy.business.flow.mfa

import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.PasskeyConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionMfaManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var uncheckedMfaConfig: EnabledMfaConfig

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @SpyK
    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionMfaManager

    @Test
    fun `getFollowUpSteps - Returns the MFA step the account calls for when none is present`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS)
        }
        coEvery { manager.getRequiredMfaStepOrNull(session) } returns InteractiveFlowStep.MFA_CHALLENGE

        assertEquals(listOf(InteractiveFlowStep.MFA_CHALLENGE), manager.getFollowUpSteps(session))
    }

    @Test
    fun `getFollowUpSteps - Empty when the account calls for no MFA step`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS)
        }
        coEvery { manager.getRequiredMfaStepOrNull(session) } returns null

        assertTrue(manager.getFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getFollowUpSteps - Empty when a challenge is already present`() = runTest {
        // getRequiredMfaStepOrNull is left unstubbed: reaching the assertion proves it was never consulted.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
        }

        assertTrue(manager.getFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getFollowUpSteps - Empty when an enrollment is already present`() = runTest {
        // getRequiredMfaStepOrNull is left unstubbed: reaching the assertion proves it was never consulted.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
        }

        assertTrue(manager.getFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getChallengeFollowUpSteps - Returns MFA_CHALLENGE when MFA is enabled and the account is enrolled`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { mfaPassed } returns false
                every { steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
                every { userId } returns UUID.randomUUID()
            }
            every { uncheckedMfaConfig.enabled } returns true
            every { uncheckedMfaConfig.totp } returns true
            every { uncheckedMfaConfig.passkey } returns null
            coEvery { totpManager.findEnrolledMethodTypes(any()) } returns listOf(MfaMethodType.TOTP)

            assertEquals(listOf(InteractiveFlowStep.MFA_CHALLENGE), manager.getChallengeFollowUpSteps(session))
        }

    @Test
    fun `getChallengeFollowUpSteps - Empty when the account is not enrolled, even where MFA is required`() = runTest {
        // signedUp is left unstubbed: reaching the assertion proves the account signing up was never consulted.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
            every { userId } returns UUID.randomUUID()
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(any()) } returns emptyList()

        assertTrue(manager.getChallengeFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getChallengeFollowUpSteps - Empty when MFA is disabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
        }
        every { uncheckedMfaConfig.enabled } returns false

        assertTrue(manager.getChallengeFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getChallengeFollowUpSteps - Empty when an MFA step is already present`() = runTest {
        // uncheckedMfaConfig and totpManager are left unstubbed: reaching the assertion proves neither was consulted.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.MFA_CHALLENGE)
        }

        assertTrue(manager.getChallengeFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `getChallengeFollowUpSteps - Empty when the session holds no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
            every { userId } returns null
        }
        every { uncheckedMfaConfig.enabled } returns true

        assertTrue(manager.getChallengeFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `isMfaPending - True while the account calls for a second factor the session has not passed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
        }
        coEvery { manager.getRequiredMfaStepOrNull(session) } returns InteractiveFlowStep.MFA_CHALLENGE

        assertTrue(manager.isMfaPending(session))
    }

    @Test
    fun `isMfaPending - False once the session passed its second factor`() = runTest {
        // getRequiredMfaStepOrNull is left unstubbed: reaching the assertion proves it was never consulted.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns true
        }

        assertFalse(manager.isMfaPending(session))
    }

    @Test
    fun `isMfaPending - False where the account calls for no second factor`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
        }
        coEvery { manager.getRequiredMfaStepOrNull(session) } returns null

        assertFalse(manager.isMfaPending(session))
    }

    @Test
    fun `isMfaPending - False for a session holding no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { mfaPassed } returns false
            every { userId } returns null
        }
        every { uncheckedMfaConfig.enabled } returns true

        assertFalse(manager.isMfaPending(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns null when MFA is disabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { uncheckedMfaConfig.enabled } returns false

        assertNull(manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns null for a session holding no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
        }
        every { uncheckedMfaConfig.enabled } returns true

        assertNull(manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns MFA_CHALLENGE when the user is enrolled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns UUID.randomUUID()
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(any()) } returns listOf(MfaMethodType.TOTP)

        assertEquals(InteractiveFlowStep.MFA_CHALLENGE, manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns MFA_ENROLLMENT on sign-up when not enrolled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns UUID.randomUUID()
            every { signedUp } returns true
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(any()) } returns emptyList()

        assertEquals(InteractiveFlowStep.MFA_ENROLLMENT, manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns MFA_ENROLLMENT on sign-in when required and not enrolled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns UUID.randomUUID()
            every { signedUp } returns false
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.required } returns true
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(any()) } returns emptyList()

        assertEquals(InteractiveFlowStep.MFA_ENROLLMENT, manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `getRequiredMfaStepOrNull - Returns null on sign-in when not enrolled and not required`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns UUID.randomUUID()
            every { signedUp } returns false
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.required } returns false
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(any()) } returns emptyList()

        assertNull(manager.getRequiredMfaStepOrNull(session))
    }

    @Test
    fun `withdrawSecondFactor - Takes the second factor's steps out, then the pass`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val withoutSteps = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }
        val withdrawn = mockk<OnGoingInteractiveFlowSession>()
        coEvery {
            sessionManager.removeSteps(
                session,
                setOf(
                    InteractiveFlowStep.MFA_ENROLLMENT,
                    InteractiveFlowStep.TOTP_ENROLLMENT,
                    InteractiveFlowStep.PASSKEY_ENROLLMENT,
                    InteractiveFlowStep.MFA_CHALLENGE,
                    InteractiveFlowStep.TOTP_CHALLENGE,
                    InteractiveFlowStep.PASSKEY_CHALLENGE
                )
            )
        } returns withoutSteps
        coEvery { sessionManager.unsetMfaPassed(withoutSteps) } returns withdrawn

        assertSame(withdrawn, manager.withdrawSecondFactor(session))
    }

    @Test
    fun `withdrawSecondFactor - Unsets no pass the session has not recorded`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val withoutSteps = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }
        coEvery { sessionManager.removeSteps(session, any()) } returns withoutSteps

        assertSame(withoutSteps, manager.withdrawSecondFactor(session))
        coVerify(exactly = 0) { sessionManager.unsetMfaPassed(any()) }
    }

    @Test
    fun `getFollowUpSteps - Empty once the session passed its second factor, as a passkey signing it in does`() =
        runTest {
            // getRequiredMfaStepOrNull is left unstubbed: reaching the assertion proves it was never consulted.
            val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

            assertTrue(manager.getFollowUpSteps(session).isEmpty())
        }

    @Test
    fun `getChallengeFollowUpSteps - Empty once a passkey proving the account passed its second factor`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertTrue(manager.getChallengeFollowUpSteps(session).isEmpty())
    }

    @Test
    fun `findEnrolledMethodTypes - Lists the enabled methods the account holds`() = runTest {
        val userId = UUID.randomUUID()
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns PasskeyConfig(rpId = "example.com")
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { passkeyManager.isEnrolled(userId) } returns true

        assertEquals(listOf(MfaMethodType.PASSKEY), manager.findEnrolledMethodTypes(userId))
    }

    @Test
    fun `findEnrolledMethodTypes - Counts no passkey while passkeys are disabled`() = runTest {
        // passkeyManager is left unstubbed: reaching the assertion proves the passkeys were never read.
        val userId = UUID.randomUUID()
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns null
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

        assertEquals(listOf(MfaMethodType.TOTP), manager.findEnrolledMethodTypes(userId))
    }

    @Test
    fun `getUsableMethodTypes - Leaves the passkey out where the pages said their browser cannot use one`() {
        val session = mockk<OnGoingInteractiveFlowSession> { every { passkeyUsable } returns false }
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns PasskeyConfig(rpId = "example.com")

        assertEquals(listOf(MfaMethodType.TOTP), manager.getUsableMethodTypes(session))
    }

    @Test
    fun `getUsableMethodTypes - Keeps the passkey where the pages said nothing`() {
        val session = mockk<OnGoingInteractiveFlowSession> { every { passkeyUsable } returns null }
        every { uncheckedMfaConfig.totp } returns true
        every { uncheckedMfaConfig.passkey } returns PasskeyConfig(rpId = "example.com")

        assertEquals(listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY), manager.getUsableMethodTypes(session))
    }
}
