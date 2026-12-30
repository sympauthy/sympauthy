package com.sympauthy.business.flow.step.mfaenrollment

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.interactiveFlowSessionConcurrentModificationExceptionOf
import com.sympauthy.business.flow.mfa.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.flow.mfa.MfaPassOver
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.PasskeyConfig
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentEntity
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentRepository
import io.micronaut.data.exceptions.EntityExistsException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class MfaEnrollmentInteractiveFlowStepManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @MockK
    lateinit var enrollmentRepository: InteractiveFlowSessionStepMfaEnrollmentRepository

    private val userId = UUID.randomUUID()
    private val sessionId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()

    private fun managerWith(mfaConfig: MfaConfig) = MfaEnrollmentInteractiveFlowStepManager(
        sessionManager = sessionManager,
        mfaManager = mfaManager,
        uncheckedMfaConfig = mfaConfig,
        enrollmentRepository = enrollmentRepository
    )

    private val optionalMfa = EnabledMfaConfig(totp = true, passkey = null, required = false)
    private val requiredMfa = EnabledMfaConfig(totp = true, passkey = null, required = true)
    private val requiredBoth = EnabledMfaConfig(
        totp = true,
        passkey = PasskeyConfig(rpId = "example.com"),
        required = true
    )

    private val passkeyOnly = EnabledMfaConfig(
        totp = false,
        passkey = PasskeyConfig(rpId = "example.com"),
        required = true
    )

    private val totp = AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpEnroll)
    private val passkey = AvailableMfaMethod(
        type = MfaMethodType.PASSKEY,
        page = InteractiveFlowStepPage.MfaPasskeyEnroll
    )

    /** A session standing on the first choice: nothing enrolled, no second factor passed. */
    private fun onFirstChoice(flowType: InteractiveFlowType = InteractiveFlowType.OAUTH2_AUTHORIZE) {
        every { session.mfaPassed } returns false
        every { session.flowType } returns flowType
    }

    /** A session that enrolled [enrolled] in it, which passed its second factor. */
    private fun enrolledInSession(enrolled: InteractiveFlowStep, skipped: Boolean = false) {
        every { session.id } returns sessionId
        every { session.mfaPassed } returns true
        every { session.userId } returns userId
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.steps } returns
            listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT, enrolled)
        coEvery { enrollmentRepository.findBySessionId(sessionId) } returns if (skipped) {
            InteractiveFlowSessionStepMfaEnrollmentEntity(sessionId, LocalDateTime.now())
        } else {
            null
        }
    }

    @Test
    fun `getEnrollmentRoutingResult - Offer TOTP enrollment with skip where optional and not standalone`() = runTest {
        val manager = managerWith(optionalMfa)
        onFirstChoice()
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP)

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaMethodSelection(methods = listOf(totp), skippable = true), result)
    }

    @Test
    fun `getEnrollmentRoutingResult - Auto-redirect to TOTP enrollment where required`() = runTest {
        val manager = managerWith(requiredMfa)
        onFirstChoice()
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP)

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll), result)
    }

    @Test
    fun `getEnrollmentRoutingResult - Offer both methods and no skip where required with both enabled`() = runTest {
        val manager = managerWith(requiredBoth)
        onFirstChoice()
        every { session.passkeyUsable } returns null
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaMethodSelection(methods = listOf(totp, passkey), skippable = false), result)
    }

    @Test
    fun `getEnrollmentRoutingResult - Offer TOTP alone when standalone, even where passkeys are enabled`() = runTest {
        val manager = managerWith(optionalMfa)
        onFirstChoice(InteractiveFlowType.MFA_ENROLLMENT)
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        val result = manager.getEnrollmentRoutingResult(session)

        assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll), result)
    }

    @Test
    fun `getEnrollmentRoutingResult - Offer the other method and a skip on a second choice, even when required`() =
        runTest {
            val manager = managerWith(requiredBoth)
            enrolledInSession(InteractiveFlowStep.PASSKEY_ENROLLMENT)
            every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
            coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)

            val result = manager.getEnrollmentRoutingResult(session)

            assertEquals(MfaMethodSelection(methods = listOf(totp), skippable = true), result)
        }

    @Test
    fun `isOnSecondChoice - Return false once the second choice is skipped`() = runTest {
        val manager = managerWith(requiredBoth)
        enrolledInSession(InteractiveFlowStep.TOTP_ENROLLMENT, skipped = true)
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        assertFalse(manager.isOnSecondChoice(session))
    }

    @Test
    fun `isOnSecondChoice - Return false where one method alone is enabled, without reading anything`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.mfaPassed } returns true
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.steps } returns listOf(
            InteractiveFlowStep.SIGN_UP,
            InteractiveFlowStep.MFA_ENROLLMENT,
            InteractiveFlowStep.TOTP_ENROLLMENT
        )
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP)

        assertFalse(manager.isOnSecondChoice(session))

        coVerify(exactly = 0) { enrollmentRepository.findBySessionId(any()) }
        coVerify(exactly = 0) { mfaManager.findEnrolledMethodTypes(any()) }
    }

    @Test
    fun `isOnSecondChoice - Return false while no method was enrolled`() = runTest {
        val manager = managerWith(requiredBoth)
        every { session.mfaPassed } returns false

        assertFalse(manager.isOnSecondChoice(session))
    }

    @Test
    fun `isEnrollmentSkippable - Return false when MFA is required`() = runTest {
        val manager = managerWith(requiredMfa)

        assertFalse(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `isEnrollmentSkippable - Return false for a standalone enrollment`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT

        assertFalse(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `isEnrollmentSkippable - Return true when optional and not standalone`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE

        assertTrue(manager.isEnrollmentSkippable(session))
    }

    @Test
    fun `isSelectionPresented - Return true under a required enrollment offering two methods`() = runTest {
        val manager = managerWith(requiredBoth)
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.passkeyUsable } returns null
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        assertTrue(manager.isSelectionPresented(session))
    }

    @Test
    fun `skipMfa - Set mfaPassed and return updated session when optional and not enrolled`() = runTest {
        val manager = managerWith(optionalMfa)
        val updatedSession = mockk<OnGoingInteractiveFlowSession>()

        every { session.id } returns sessionId
        every { session.mfaPassed } returns false
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.userId } returns userId
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, null) } returns 0
        coEvery { sessionManager.setMfaPassed(session) } returns updatedSession

        assertSame(updatedSession, manager.skipMfa(session))
    }

    @Test
    fun `skipMfa - Unset a pass-over recorded before, which no longer settles the choice`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.id } returns sessionId
        every { session.mfaPassed } returns false
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.userId } returns userId
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, null) } returns 1
        coEvery { sessionManager.setMfaPassed(session) } returns mockk()

        manager.skipMfa(session)

        coVerifyOrder {
            enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, null)
            sessionManager.setMfaPassed(session)
        }
    }

    @Test
    fun `skipMfa - Record the second choice skipped, whatever mfa required says`() = runTest {
        val manager = managerWith(requiredBoth)
        enrolledInSession(InteractiveFlowStep.PASSKEY_ENROLLMENT)
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)
        coEvery { enrollmentRepository.updateSecondChoiceSkippedDate(sessionId, any()) } returns 0
        val saved = slot<InteractiveFlowSessionStepMfaEnrollmentEntity>()
        coEvery { enrollmentRepository.save(capture(saved)) } answers { saved.captured }

        assertSame(session, manager.skipMfa(session))

        assertEquals(sessionId, saved.captured.sessionId)
        assertNotNull(saved.captured.secondChoiceSkippedDate)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `skipMfa - Record the second choice skipped on the record the session already holds`() = runTest {
        val manager = managerWith(requiredBoth)
        enrolledInSession(InteractiveFlowStep.PASSKEY_ENROLLMENT)
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)
        coEvery { enrollmentRepository.updateSecondChoiceSkippedDate(sessionId, any()) } returns 1

        assertSame(session, manager.skipMfa(session))

        coVerify(exactly = 0) { enrollmentRepository.save(any()) }
    }

    @Test
    fun `skipMfa - Record the second choice skipped on the record a concurrent write created first`() = runTest {
        val manager = managerWith(requiredBoth)
        enrolledInSession(InteractiveFlowStep.PASSKEY_ENROLLMENT)
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)
        coEvery { enrollmentRepository.updateSecondChoiceSkippedDate(sessionId, any()) } returnsMany listOf(0, 1)
        coEvery { enrollmentRepository.save(any()) } throws EntityExistsException("duplicate key")

        assertSame(session, manager.skipMfa(session))

        coVerify(exactly = 2) { enrollmentRepository.updateSecondChoiceSkippedDate(sessionId, any()) }
    }

    @Test
    fun `skipMfa - Throw when MFA is required`() = runTest {
        val manager = managerWith(requiredMfa)
        every { session.mfaPassed } returns false

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `skipMfa - Throw for a standalone enrollment`() = runTest {
        val manager = managerWith(optionalMfa)
        every { session.mfaPassed } returns false
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed_standalone", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `skipMfa - Throw when optional but user is enrolled`() = runTest {
        val manager = managerWith(optionalMfa)

        every { session.mfaPassed } returns false
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.userId } returns userId
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

        val exception = assertThrows<BusinessException> { manager.skipMfa(session) }

        assertEquals("flow.mfa.skip.not_allowed_when_enrolled", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `getEnrollmentRoutingResult - Offer what is left with the skip where the browser cannot use a passkey`() =
        runTest {
            val manager = managerWith(requiredBoth.copy(required = false))
            onFirstChoice()
            every { session.passkeyUsable } returns false
            every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

            val result = manager.getEnrollmentRoutingResult(session)

            assertEquals(MfaMethodSelection(methods = listOf(totp), skippable = true), result)
        }

    @Test
    fun `getEnrollmentRoutingResult - Send straight to the one method left where the browser cannot use a passkey`() =
        runTest {
            val manager = managerWith(requiredBoth)
            onFirstChoice()
            every { session.passkeyUsable } returns false
            every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

            val result = manager.getEnrollmentRoutingResult(session)

            assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpEnroll), result)
        }

    @Test
    fun `getEnrollmentRoutingResult - Pass over an optional choice the browser can use nothing of`() = runTest {
        val manager = managerWith(passkeyOnly.copy(required = false))
        onFirstChoice()
        every { session.passkeyUsable } returns false
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.PASSKEY)

        assertSame(MfaPassOver, manager.getEnrollmentRoutingResult(session))
    }

    @Test
    fun `getEnrollmentRoutingResult - Fail a required choice the browser can use nothing of`() = runTest {
        val manager = managerWith(passkeyOnly)
        onFirstChoice()
        every { session.passkeyUsable } returns false
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.PASSKEY)

        val exception = assertThrows<BusinessException> { manager.getEnrollmentRoutingResult(session) }

        assertEquals("flow.mfa.no_method_for_browser", exception.detailsId)
        assertFalse(exception.recoverable)
    }

    @Test
    fun `getEnrollmentRoutingResult - Pass over a second choice left with a passkey the browser cannot use`() =
        runTest {
            val manager = managerWith(requiredBoth)
            enrolledInSession(InteractiveFlowStep.TOTP_ENROLLMENT)
            every { session.passkeyUsable } returns false
            every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
            coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

            assertTrue(manager.isOnSecondChoice(session))
            assertSame(MfaPassOver, manager.getEnrollmentRoutingResult(session))
        }

    @Test
    fun `isNothingUsableOffered - Return true where the choice offers only methods the browser cannot use`() {
        val manager = managerWith(passkeyOnly.copy(required = false))
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { session.passkeyUsable } returns false
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.PASSKEY)

        assertTrue(manager.isNothingUsableOffered(session))
    }

    @Test
    fun `isNothingUsableOffered - Return false where the browser can use a method the choice offers`() {
        val manager = managerWith(optionalMfa)
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP)

        assertFalse(manager.isNothingUsableOffered(session))
    }

    @Test
    fun `routeEnrollment - Leave a choice to make as it is`() = runTest {
        val manager = managerWith(optionalMfa)
        onFirstChoice()
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP)

        assertEquals(MfaMethodSelection(methods = listOf(totp), skippable = true), manager.routeEnrollment(session))

        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    @Test
    fun `routeEnrollment - Record the first choice passed over, then pass the MFA enrollment step`() = runTest {
        val manager = managerWith(passkeyOnly.copy(required = false))
        passingOverFirstChoice()
        coEvery { enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, any()) } returns 0
        val saved = slot<InteractiveFlowSessionStepMfaEnrollmentEntity>()
        coEvery { enrollmentRepository.save(capture(saved)) } answers { saved.captured }
        coEvery { sessionManager.setMfaPassed(session) } returns mockk()

        assertSame(MfaPassOver, manager.routeEnrollment(session))

        assertNotNull(saved.captured.firstChoicePassedOverDate)
        coVerifyOrder {
            enrollmentRepository.save(any())
            sessionManager.setMfaPassed(session)
        }
    }

    @Test
    fun `routeEnrollment - Take a concurrent pass-over of the same choice as the pass-over it is`() = runTest {
        val manager = managerWith(passkeyOnly.copy(required = false))
        passingOverFirstChoice()
        coEvery { enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, any()) } returns 1
        coEvery { sessionManager.setMfaPassed(session) } throws
            interactiveFlowSessionConcurrentModificationExceptionOf(session)
        coEvery { sessionManager.fetchByIdOrNull(sessionId) } returns
            mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns true }

        assertSame(MfaPassOver, manager.routeEnrollment(session))
    }

    @Test
    fun `routeEnrollment - Fail on a concurrent write that did not pass the MFA enrollment step`() = runTest {
        val manager = managerWith(passkeyOnly.copy(required = false))
        passingOverFirstChoice()
        coEvery { enrollmentRepository.updateFirstChoicePassedOverDate(sessionId, any()) } returns 1
        val conflict = interactiveFlowSessionConcurrentModificationExceptionOf(session)
        coEvery { sessionManager.setMfaPassed(session) } throws conflict
        coEvery { sessionManager.fetchByIdOrNull(sessionId) } returns
            mockk<OnGoingInteractiveFlowSession> { every { mfaPassed } returns false }

        assertSame(conflict, assertThrows<BusinessException> { manager.routeEnrollment(session) })
    }

    @Test
    fun `routeEnrollment - Record the second choice skipped where it is passed over`() = runTest {
        val manager = managerWith(requiredBoth)
        enrolledInSession(InteractiveFlowStep.TOTP_ENROLLMENT)
        every { session.passkeyUsable } returns false
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)
        coEvery { enrollmentRepository.updateSecondChoiceSkippedDate(sessionId, any()) } returns 1

        assertSame(MfaPassOver, manager.routeEnrollment(session))

        coVerify(exactly = 0) { sessionManager.setMfaPassed(any()) }
    }

    /** A session standing on an optional first choice offering only a passkey, which its browser cannot use. */
    private fun passingOverFirstChoice() {
        onFirstChoice()
        every { session.id } returns sessionId
        every { session.passkeyUsable } returns false
        every { mfaManager.getEnabledMethodTypes() } returns listOf(MfaMethodType.PASSKEY)
    }
}
