package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditAuthProtocol
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.step.linkprovider.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.user.UserManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ReauthenticationInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowStepManager

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var handler: ReauthenticationInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `prepareUndo - Take the proof back after the second factor that followed it`() = runTest {
        val withoutSecondFactor = mockk<OnGoingInteractiveFlowSession>()
        val unproven = mockk<OnGoingInteractiveFlowSession>()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            mockk { every { primaryCredentialProven } returns true }
        coEvery { mfaManager.withdrawSecondFactor(session) } returns withoutSecondFactor
        coEvery { reauthenticationManager.markPrimaryCredentialUnproven(withoutSecondFactor) } returns unproven

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(unproven, undo.apply(session))
    }

    @Test
    fun `prepareUndo - Pass over a gate not proven`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            mockk { every { primaryCredentialProven } returns false }

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `prepareWithdrawal - Take out the gates a provider sign-in put in front of a sign-in`() = runTest {
        val withdrawn = mockk<OnGoingInteractiveFlowSession>()
        every { session.steps } returns listOf(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER,
            InteractiveFlowStep.SIGN_IN
        )
        coEvery { linkProviderManager.withdrawLinkProviderGates(session) } returns withdrawn

        assertSame(withdrawn, handler.prepareWithdrawal(session)?.apply(session))
    }

    @Test
    fun `prepareWithdrawal - Withdraw nothing on a session started for the account the gate names`() = runTest {
        every { session.steps } returns listOf(
            InteractiveFlowStep.CONFIRM,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER
        )

        assertNull(handler.prepareWithdrawal(session))
    }

    @Test
    fun `prepareTerminalEffect - Move the last authentication to the proof, and only once applied`() = runTest {
        val userId = UUID.randomUUID()
        val provenDate = LocalDateTime.of(2026, 11, 5, 10, 0)
        every { session.userId } returns userId
        every { session.flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionStepReauthentication(UUID.randomUUID(), userId, provenDate)
        coEvery { userManager.markAuthenticated(userId, provenDate) } just runs

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        coVerify(exactly = 0) { userManager.markAuthenticated(any(), any()) }

        effect.apply()

        coVerify(exactly = 1) { userManager.markAuthenticated(userId, provenDate) }
        coVerify(exactly = 0) { auditManager.recordLogon(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `prepareTerminalEffect - Record a Logon opening no session where the flow is no authorization`() = runTest {
        val userId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val provenDate = LocalDateTime.of(2026, 11, 5, 10, 0)
        every { session.userId } returns userId
        every { session.id } returns sessionId
        every { session.flowType } returns InteractiveFlowType.MFA_ENROLLMENT
        every { session.initiatingClientId } returns "web"
        every { session.mfaPassed } returns true
        every { session.steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.MFA_CHALLENGE)
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionStepReauthentication(UUID.randomUUID(), userId, provenDate)
        coEvery { userManager.markAuthenticated(userId, provenDate) } just runs

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        coVerify(exactly = 0) { auditManager.recordLogon(any(), any(), any(), any(), any(), any(), any()) }

        effect.apply()

        coVerify {
            auditManager.recordLogon(sessionId, userId, "web", null, AuditAuthProtocol.UNKNOWN, isMfa = true, null)
        }
    }

    @Test
    fun `prepareTerminalEffect - Record the passkey that proved the account on the Logon`() = runTest {
        val userId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val provenDate = LocalDateTime.of(2026, 11, 5, 10, 0)
        every { session.userId } returns userId
        every { session.id } returns sessionId
        every { session.flowType } returns InteractiveFlowType.LINK_PROVIDER
        every { session.initiatingClientId } returns "web"
        every { session.mfaPassed } returns true
        every { session.steps } returns listOf(
            InteractiveFlowStep.CONFIRM,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER
        )
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionStepReauthentication(UUID.randomUUID(), userId, provenDate, UUID.randomUUID())
        coEvery { userManager.markAuthenticated(userId, provenDate) } just runs

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify {
            auditManager.recordLogon(
                sessionId, userId, "web", null, AuditAuthProtocol.UNKNOWN, isMfa = true, AuditAuthFactor.WEBAUTHN
            )
        }
    }

    @Test
    fun `prepareTerminalEffect - Have no effect where no credential was proven`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `nextPageOrNull - Return SignIn when the session carries no re-authentication record`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(
            InteractiveFlowStepPage.SignIn(userId = null, signUpAllowed = false, passwordResetAllowed = false),
            handler.nextPageOrNull(session, mockk())
        )
    }

    @Test
    fun `nextPageOrNull - Return SignIn naming the account, with no sign-up or reset, until it is proven`() =
        runTest {
            val accountId = UUID.randomUUID()
            val record = mockk<InteractiveFlowSessionStepReauthentication> {
                every { primaryCredentialProven } returns false
                every { userId } returns accountId
            }
            coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns record

            assertEquals(
                InteractiveFlowStepPage.SignIn(userId = accountId, signUpAllowed = false, passwordResetAllowed = false),
                handler.nextPageOrNull(session, mockk())
            )
        }

    @Test
    fun `nextPageOrNull - Return null once the primary credential is proven`() = runTest {
        val record = mockk<InteractiveFlowSessionStepReauthentication> {
            every { primaryCredentialProven } returns true
        }
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns record

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `debugInformation - Name the account to prove and when its primary credential was proven`() = runTest {
        val userId = UUID.randomUUID()
        val provenDate = LocalDateTime.now()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionStepReauthentication(
                sessionId = UUID.randomUUID(),
                userId = userId,
                primaryCredentialProvenDate = provenDate
            )

        assertEquals(
            listOf(
                DebugInformation.Text("user_id", userId.toString()),
                DebugInformation.Date("primary_credential_proven_at", provenDate)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emit the code with no value when the session carries no record`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(
            listOf(
                DebugInformation.Text("user_id", null),
                DebugInformation.Date("primary_credential_proven_at", null)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Answer for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("user_id", "primary_credential_proven_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `followUpSteps - Ask for a challenge of the second factor the account has`() = runTest {
        every { session.steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
        coEvery { mfaManager.getChallengeFollowUpSteps(session) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)

        assertEquals(listOf(InteractiveFlowStep.MFA_CHALLENGE), handler.followUpSteps(session))
    }
}
