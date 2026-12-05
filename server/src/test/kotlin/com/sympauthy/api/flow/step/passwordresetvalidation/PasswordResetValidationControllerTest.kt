package com.sympauthy.api.flow.step.passwordresetvalidation

import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.step.passwordresetvalidation.manager.InteractiveFlowSessionPasswordResetValidationManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetValidationControllerTest {

    @MockK
    lateinit var passwordResetFlowManager: InteractiveAuthFlowSessionPasswordResetManager

    @MockK
    lateinit var validationManager: InteractiveFlowSessionPasswordResetValidationManager

    @MockK
    lateinit var passwordResetManager: InteractiveFlowSessionPasswordResetManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        PasswordResetValidationController(
            passwordResetFlowManager, validationManager, passwordResetManager, validationCodeManager, pageUriMapper,
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val redirectUri = URI.create("https://flow.example.com/reset/password?state=encoded-state")

    private inline fun <reified R : Any> givenTheStepAnswered() {
        every { passwordResetFlowManager.checkOffered(flow) } returns Unit
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<R, R>(eq("encoded-state"), any(), any(), any(), any())
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> R?>(2)
            val mapRedirectUriToResource = arg<suspend (URI) -> R>(3)
            val mapResultToResource = arg<suspend (R) -> R>(4)
            run(session, flow)?.let { mapResultToResource(it) } ?: mapRedirectUriToResource(redirectUri)
        }
    }

    private fun reset(codeProvenDate: LocalDateTime?) = InteractiveFlowSessionPasswordReset(
        sessionId = UUID.randomUUID(),
        login = "ada@example.com",
        userId = userId,
        requestedDate = LocalDateTime.now(),
        codeProvenDate = codeProvenDate
    )

    @Test
    fun `getValidationConfiguration - Publishes the configured code length beside the login`() = runTest {
        givenTheStepAnswered<ResetPasswordValidationFlowResource>()
        every { session.userId } returns null
        every { session.steps } returns emptyList()
        val passwordReset = reset(codeProvenDate = null)
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns passwordReset
        every { passwordResetFlowManager.getResendDate(passwordReset) } returns null
        every { validationCodeManager.validationCodeLength } returns 8
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null

        val result = controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals("ada@example.com", result.login)
        assertEquals(8, result.codeLength)
        assertNull(result.redirectUrl)
    }

    @Test
    fun `getValidationConfiguration - Publishes no code length beside the redirect when no reset was asked for`() =
        runTest {
            givenTheStepAnswered<ResetPasswordValidationFlowResource>()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

            val result =
                controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.codeLength)
        }

    @Test
    fun `getValidationConfiguration - Publishes no code length beside the redirect once a code proved the account`() =
        runTest {
            givenTheStepAnswered<ResetPasswordValidationFlowResource>()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(LocalDateTime.now())

            val result =
                controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.codeLength)
        }
}
