package com.sympauthy.business.flow.reauth.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSessionReauthentication
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import com.sympauthy.business.flow.model.PurposeDebugInformation
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.config.model.EnabledMfaConfig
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ReauthenticationInteractiveFlowPurposeHandlerTest {

    @MockK
    lateinit var reauthenticationManager: InteractiveFlowSessionReauthenticationManager

    @MockK
    lateinit var uncheckedMfaConfig: EnabledMfaConfig

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var userManager: UserManager

    @InjectMockKs
    lateinit var handler: ReauthenticationInteractiveFlowPurposeHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `prepareTerminalEffect - Moves the last authentication to the proof, and only once applied`() = runTest {
        val userId = UUID.randomUUID()
        val provenDate = LocalDateTime.of(2026, 11, 5, 10, 0)
        every { session.userId } returns userId
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionReauthentication(UUID.randomUUID(), userId, provenDate)
        coEvery { userManager.markAuthenticated(userId, provenDate) } just runs

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        coVerify(exactly = 0) { userManager.markAuthenticated(any(), any()) }

        effect.apply()

        coVerify(exactly = 1) { userManager.markAuthenticated(userId, provenDate) }
    }

    @Test
    fun `prepareTerminalEffect - Has no effect where no credential was proven`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `nextStepOrNull - Returns SignIn when the session carries no re-authentication record`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(
            InteractiveFlowStep.SignIn(userId = null, signUpAllowed = false, passwordResetAllowed = false),
            handler.nextStepOrNull(session)
        )
    }

    @Test
    fun `nextStepOrNull - Returns SignIn naming the account, with no sign-up or reset, until it is proven`() =
        runTest {
            val accountId = UUID.randomUUID()
            val record = mockk<InteractiveFlowSessionReauthentication> {
                every { primaryCredentialProven } returns false
                every { userId } returns accountId
            }
            coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns record

            assertEquals(
                InteractiveFlowStep.SignIn(userId = accountId, signUpAllowed = false, passwordResetAllowed = false),
                handler.nextStepOrNull(session)
            )
        }

    @Test
    fun `nextStepOrNull - Returns null once the primary credential is proven`() = runTest {
        val record = mockk<InteractiveFlowSessionReauthentication> {
            every { primaryCredentialProven } returns true
        }
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns record

        assertNull(handler.nextStepOrNull(session))
    }

    @Test
    fun `debugInformation - Names the account to prove and when its primary credential was proven`() = runTest {
        val userId = UUID.randomUUID()
        val provenDate = LocalDateTime.now()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionReauthentication(
                sessionId = UUID.randomUUID(),
                userId = userId,
                primaryCredentialProvenDate = provenDate
            )

        assertEquals(
            listOf(
                PurposeDebugInformation.Text("user_id", userId.toString()),
                PurposeDebugInformation.Date("primary_credential_proven_at", provenDate)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emits the code with no value when the session carries no record`() = runTest {
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns null

        assertEquals(
            listOf(
                PurposeDebugInformation.Text("user_id", null),
                PurposeDebugInformation.Date("primary_credential_proven_at", null)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("user_id", "primary_credential_proven_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `followUpPurposes - Appends MFA_CHALLENGE when MFA is enabled and the account is enrolled`() = runTest {
        val userId = UUID.randomUUID()
        every { session.purposes } returns listOf(InteractiveFlowPurpose.REAUTHENTICATION)
        every { session.userId } returns userId
        every { uncheckedMfaConfig.enabled } returns true
        val user = mockk<User>()
        coEvery { sessionManager.getUser(session) } returns user
        coEvery { totpManager.isEnrolled(user) } returns true

        assertEquals(listOf(InteractiveFlowPurpose.MFA_CHALLENGE), handler.followUpPurposes(session))
    }

    @Test
    fun `followUpPurposes - Empty when the account is not enrolled`() = runTest {
        val userId = UUID.randomUUID()
        every { session.purposes } returns listOf(InteractiveFlowPurpose.REAUTHENTICATION)
        every { session.userId } returns userId
        every { uncheckedMfaConfig.enabled } returns true
        val user = mockk<User>()
        coEvery { sessionManager.getUser(session) } returns user
        coEvery { totpManager.isEnrolled(user) } returns false

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }

    @Test
    fun `followUpPurposes - Empty when MFA is disabled`() = runTest {
        every { session.purposes } returns listOf(InteractiveFlowPurpose.REAUTHENTICATION)
        every { uncheckedMfaConfig.enabled } returns false

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }

    @Test
    fun `followUpPurposes - Empty when an MFA purpose is already present`() = runTest {
        // uncheckedMfaConfig / totpManager are left unstubbed: reaching the assertion proves the handler
        // short-circuited on the already-present MFA purpose before consulting them.
        every { session.purposes } returns listOf(
            InteractiveFlowPurpose.REAUTHENTICATION,
            InteractiveFlowPurpose.MFA_CHALLENGE
        )

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }

    @Test
    fun `followUpPurposes - Empty when the session has no user`() = runTest {
        every { session.purposes } returns listOf(InteractiveFlowPurpose.REAUTHENTICATION)
        every { session.userId } returns null
        every { uncheckedMfaConfig.enabled } returns true

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }
}
