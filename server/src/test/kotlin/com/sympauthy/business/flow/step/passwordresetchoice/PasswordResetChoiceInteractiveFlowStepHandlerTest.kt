package com.sympauthy.business.flow.step.passwordresetchoice

import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.password.HashedPassword
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordManager.PasswordReplacement
import com.sympauthy.business.password.PasswordResetMessageSender
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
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
class PasswordResetChoiceInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var grantManager: GrantManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var messageSender: PasswordResetMessageSender

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var handler: PasswordResetChoiceInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val userId = UUID.randomUUID()
    private val newPassword = HashedPassword(byteArrayOf(1), byteArrayOf(2))
    private val requestedDate = LocalDateTime.of(2026, 11, 15, 9, 50)
    private val provenDate = requestedDate.plusMinutes(1)

    private fun reset(
        codeProvenDate: LocalDateTime? = null,
        newPassword: HashedPassword? = null
    ) = InteractiveFlowSessionStepPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = userId,
        requestedDate = requestedDate,
        codeProvenDate = codeProvenDate,
        newPassword = newPassword,
        passwordChosenDate = newPassword?.let { requestedDate.plusMinutes(2) }
    )

    @Test
    fun `prepareUndo - Drops the password chosen`() = runTest {
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = provenDate, newPassword = newPassword)
        coJustRun { passwordResetManager.dropChosenPassword(session) }

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(session, undo.apply(session))
        coVerify { passwordResetManager.dropChosenPassword(session) }
    }

    @Test
    fun `prepareUndo - Passes where no password was chosen`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = provenDate)

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Is settled before a code proved the account`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Asks for the new password once the code proved the account`() = runTest {
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = provenDate)

        assertEquals(InteractiveFlowStepPage.ResetPasswordChoose, handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Is settled once the new password is chosen`() = runTest {
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = provenDate, newPassword = newPassword)

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Is settled where the session holds another account than the code proved`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = provenDate)

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Is settled where the session holds no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `prepareTerminalEffect - Replaces the password, ties the grant to it, revokes the old ones, and tells`() =
        runTest {
            val user = mockk<User> {
                every { id } returns this@PasswordResetChoiceInteractiveFlowStepHandlerTest.userId
            }
            val newPasswordId = UUID.randomUUID()
            val replacedIds = listOf(UUID.randomUUID(), UUID.randomUUID())
            every { session.userId } returns userId
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
                reset(codeProvenDate = provenDate, newPassword = newPassword)
            coEvery { userManager.findById(userId) } returns user
            coEvery { collectedClaimManager.findVerifiedEmailOrNull(userId) } returns "person@example.com"
            coEvery { passwordManager.replacePasswords(user, newPassword) } returns
                PasswordReplacement(newPasswordId, replacedIds)
            coJustRun { authorizationManager.setPasswordId(session, newPasswordId) }
            coEvery { grantManager.revokeGrantsByPasswords(userId, replacedIds, any()) } returns 2
            coJustRun { messageSender.sendPasswordChanged("person@example.com", any()) }

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session)
            )
            coVerify(exactly = 0) { passwordManager.replacePasswords(any(), any()) }
            coVerify(exactly = 0) { messageSender.sendPasswordChanged(any(), any()) }

            effect.apply()

            // The mail is written with the change it reports, inside the completion transaction.
            coVerifyOrder {
                passwordManager.replacePasswords(user, newPassword)
                authorizationManager.setPasswordId(session, newPasswordId)
                grantManager.revokeGrantsByPasswords(userId, replacedIds, any())
                messageSender.sendPasswordChanged("person@example.com", any())
            }
        }

    @Test
    fun `prepareTerminalEffect - Has no effect for a reset that chose no password`() = runTest {
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = provenDate)

        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `prepareTerminalEffect - Has no effect where the end-user signed in otherwise`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `prepareTerminalEffect - Has no effect where the session holds no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertEquals(PreparedTerminalEffect.None, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `debugInformation - Names when the new password was chosen, and nothing of the password`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = provenDate, newPassword = newPassword)

        assertEquals(
            listOf(DebugInformation.Date("password_chosen_at", requestedDate.plusMinutes(2))),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emits the code with no value when the session carries no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertEquals(listOf(DebugInformation.Date("password_chosen_at", null)), handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("password_chosen_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
