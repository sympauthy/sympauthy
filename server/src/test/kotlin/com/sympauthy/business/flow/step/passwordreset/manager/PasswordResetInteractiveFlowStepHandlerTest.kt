package com.sympauthy.business.flow.step.passwordreset.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import io.mockk.coEvery
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @InjectMockKs
    lateinit var handler: PasswordResetInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val userId = UUID.randomUUID()
    private val requestedDate = LocalDateTime.of(2026, 11, 15, 9, 50)

    private fun reset(userId: UUID? = this.userId) = InteractiveFlowSessionStepPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = userId,
        requestedDate = requestedDate
    )

    @Test
    fun `nextPageOrNull - Presents the reset page while the session holds no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        assertEquals(InteractiveFlowStepPage.ResetPassword, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once an identifier is submitted`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Is settled once an identifier no code went to is submitted`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(userId = null)

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `debugInformation - Names the account a code went to and when it was asked for`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        val information = handler.debugInformation(session)

        assertEquals(
            listOf(
                DebugInformation.Text("code_sent_to_user_id", userId.toString()),
                DebugInformation.Date("requested_at", requestedDate)
            ),
            information
        )
        // Not the identifier typed, which may be somebody else's address.
        assertTrue(information.none { it.value == "person@example.com" })
    }

    @Test
    fun `debugInformation - Emits every code with no value when the session carries no reset`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

        val information = handler.debugInformation(session)

        assertEquals(listOf("code_sent_to_user_id", "requested_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("code_sent_to_user_id", "requested_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
