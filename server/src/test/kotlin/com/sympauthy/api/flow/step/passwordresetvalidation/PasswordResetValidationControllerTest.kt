package com.sympauthy.api.flow.step.passwordresetvalidation

import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.passwordresetvalidation.manager.PasswordResetValidationInteractiveFlowStepManager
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
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var validationManager: PasswordResetValidationInteractiveFlowStepManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        PasswordResetValidationController(
            passwordResetManager, validationManager, validationCodeManager, pageUriMapper,
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(
        InteractiveFlowStep.PASSWORD_RESET_VALIDATION, InteractiveFlowStepPage.ResetPasswordValidate
    )
    private val redirectUri = URI.create("https://flow.example.com/reset/password?state=encoded-state")

    private inline fun <reified R : Any> givenTheStepAnswered() {
        every { passwordResetManager.checkOffered(flow) } returns Unit
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithCurrentStepThenRunAndRedirect<R, R>(
                    eq("encoded-state"), any(), any(), any(), any()
                )
        } coAnswers {
            val run = arg<
                suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) -> R?
                >(2)
            val mapRedirectUriToResource = arg<suspend (URI) -> R>(3)
            val mapResultToResource = arg<suspend (R) -> R>(4)
            run(session, flow, current)?.let { mapResultToResource(it) } ?: mapRedirectUriToResource(redirectUri)
        }
    }

    private fun reset(codeProvenDate: LocalDateTime?) = InteractiveFlowSessionStepPasswordReset(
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
        coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns passwordReset
        every { passwordResetManager.getResendDate(passwordReset) } returns null
        every { validationCodeManager.validationCodeLength } returns 8
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                session, current, "encoded-state", InteractiveFlowStep.PASSWORD_RESET_VALIDATION
            )
        } returns null

        val result = controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals("ada@example.com", result.login)
        assertEquals(8, result.codeLength)
        assertNull(result.redirectUrl)
    }

    @Test
    fun `getValidationConfiguration - Publishes no code length beside the redirect when no reset was asked for`() =
        runTest {
            givenTheStepAnswered<ResetPasswordValidationFlowResource>()
            coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns null

            val result =
                controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.codeLength)
        }

    @Test
    fun `getValidationConfiguration - Publishes no code length beside the redirect once a code proved the account`() =
        runTest {
            givenTheStepAnswered<ResetPasswordValidationFlowResource>()
            coEvery { passwordResetManager.fetchCarriedPasswordResetOrNull(session) } returns reset(LocalDateTime.now())

            val result =
                controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.codeLength)
        }
}
