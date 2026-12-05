package com.sympauthy.business.flow.step.passwordresetvalidation.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetValidationInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @InjectMockKs
    lateinit var handler: PasswordResetValidationInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val userId = UUID.randomUUID()
    private val requestedDate = LocalDateTime.of(2026, 11, 15, 9, 50)

    private fun reset(
        userId: UUID? = this.userId,
        codeProvenDate: LocalDateTime? = null
    ) = InteractiveFlowSessionStepPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = userId,
        requestedDate = requestedDate,
        codeProvenDate = codeProvenDate
    )

    @Test
    fun `prepareUndo - Withdraws the reset whose code proved the account`() = runTest {
        val withdrawn = mockk<OnGoingInteractiveFlowSession>()
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = requestedDate.plusMinutes(1))
        coEvery { passwordResetManager.withdrawReset(session) } returns withdrawn

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(withdrawn, undo.apply(session))
    }

    @Test
    fun `prepareUndo - Passes where no code proved the account`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Asks for the code until one proves the account`() = runTest {
        every { session.userId } returns null
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertEquals(InteractiveFlowStepPage.ResetPasswordValidate, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Asks for the code for an identifier no code went to`() = runTest {
        every { session.userId } returns null
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(userId = null)

        assertEquals(InteractiveFlowStepPage.ResetPasswordValidate, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once a code proved the account`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = requestedDate.plusMinutes(1))

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled where the end-user signed in before proving a code`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled where the session holds no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `debugInformation - Names when a code proved the account`() = runTest {
        val provenDate = requestedDate.plusMinutes(1)
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = provenDate)

        assertEquals(
            listOf(DebugInformation.Date("code_proven_at", provenDate)),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emits the code with no value when the session carries no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertEquals(listOf(DebugInformation.Date("code_proven_at", null)), handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("code_proven_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
