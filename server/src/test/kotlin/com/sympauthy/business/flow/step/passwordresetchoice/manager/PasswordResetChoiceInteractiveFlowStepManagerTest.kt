package com.sympauthy.business.flow.step.passwordresetchoice.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.HashedPassword
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.justRun
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionPasswordResetChoiceManagerTest {

    @MockK
    lateinit var resetManager: InteractiveAuthFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordResetManager: InteractiveFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionPasswordResetChoiceManager

    private val userId = UUID.randomUUID()
    private val flow = mockk<InteractiveFlow>()
    private val session = mockk<OnGoingInteractiveFlowSession>()

    @BeforeEach
    fun offerTheReset() {
        justRun { resetManager.checkOffered(flow) }
    }

    private fun reset(codeProvenDate: LocalDateTime? = null) = InteractiveFlowSessionPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = userId,
        requestedDate = LocalDateTime.now(),
        codeProvenDate = codeProvenDate
    )

    @Test
    fun `choosePassword - Holds the new password hashed until the session completes`() = runTest {
        val passwordReset = reset(codeProvenDate = LocalDateTime.now())
        val hashed = HashedPassword(byteArrayOf(1), byteArrayOf(2))
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns passwordReset
        coEvery {
            passwordManager.hashPassword(
                "new-s3cret",
                missingDetailsId = "flow.password.reset.missing_password",
                missingDescriptionId = "description.flow.password.reset.missing_password"
            )
        } returns hashed
        coEvery { passwordResetManager.markPasswordChosen(session, passwordReset, hashed) } returns passwordReset

        assertSame(session, manager.choosePassword(session, flow, "new-s3cret"))

        coVerify { passwordResetManager.markPasswordChosen(session, passwordReset, hashed) }
        coVerify(exactly = 0) { passwordManager.replacePasswords(any(), any()) }
    }

    @Test
    fun `choosePassword - Leaves a session whose code proved nothing yet unchanged`() = runTest {
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset()

        assertSame(session, manager.choosePassword(session, flow, "new-s3cret"))

        coVerify(exactly = 0) { passwordManager.hashPassword(any(), any(), any()) }
    }

    @Test
    fun `choosePassword - Leaves a session holding another account than the code proved unchanged`() = runTest {
        every { session.userId } returns UUID.randomUUID()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns
            reset(codeProvenDate = LocalDateTime.now())

        assertSame(session, manager.choosePassword(session, flow, "new-s3cret"))

        coVerify(exactly = 0) { passwordManager.hashPassword(any(), any(), any()) }
    }

    @Test
    fun `choosePassword - Records no password the rules refuse`() = runTest {
        val passwordReset = reset(codeProvenDate = LocalDateTime.now())
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns passwordReset
        coEvery { passwordManager.hashPassword("short", any(), any()) } throws recoverableBusinessExceptionOf(
            detailsId = "flow.password.too_short",
            descriptionId = "description.flow.password.too_short",
            "minLength" to "15"
        )

        val exception = assertThrows<BusinessException> { manager.choosePassword(session, flow, "short") }

        assertEquals("flow.password.too_short", exception.detailsId)
        coVerify(exactly = 0) { passwordResetManager.markPasswordChosen(any(), any(), any()) }
    }
}
