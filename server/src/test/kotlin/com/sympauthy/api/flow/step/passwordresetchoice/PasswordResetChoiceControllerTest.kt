package com.sympauthy.api.flow.step.passwordresetchoice

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasswordRuleResource
import com.sympauthy.api.flow.PasswordRuleResourceMapper
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordresetchoice.PasswordResetChoiceInteractiveFlowStepManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordRule
import com.sympauthy.business.securitycontext.edge.observedRequestOf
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
class PasswordResetChoiceControllerTest {

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var choiceManager: PasswordResetChoiceInteractiveFlowStepManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        PasswordResetChoiceController(
            passwordResetManager, choiceManager, passwordManager,
            PasswordRuleResourceMapper(), pageUriMapper, interactiveAuthFlowSessionControllerUtil
        )
    }

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(
        InteractiveFlowStep.PASSWORD_RESET_CHOICE,
        InteractiveFlowStepPage.ResetPasswordChoose,
        session
    )
    private val redirectUri = URI.create("https://flow.example.com/reset/code?state=encoded-state")

    private inline fun <reified R : Any> givenTheStepAnswered() {
        every { passwordResetManager.checkOffered(session, flow) } returns Unit
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<R, R>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.PASSWORD_RESET_CHOICE), any(), any(), any()
                )
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) -> R?>(3)
            val mapRedirectUriToResource = arg<suspend (URI) -> R>(4)
            val mapResultToResource = arg<suspend (R) -> R>(5)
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
    fun `getChoiceConfiguration - Publish the password rules once a code proved the account`() = runTest {
        givenTheStepAnswered<ResetPasswordChoiceFlowResource>()
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(LocalDateTime.now())
        every { passwordManager.getPasswordRules() } returns
            listOf(PasswordRule.MinLength(15), PasswordRule.MaxLength(128))
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                session, current, "encoded-state", InteractiveFlowStep.PASSWORD_RESET_CHOICE
            )
        } returns null

        val result = controller.getChoiceConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals("ada@example.com", result.login)
        assertEquals(
            listOf(
                PasswordRuleResource(code = "min_length", type = "integer", value = 15),
                PasswordRuleResource(code = "max_length", type = "integer", value = 128)
            ),
            result.passwordRules
        )
        assertNull(result.redirectUrl)
    }

    @Test
    fun `getChoiceConfiguration - Publish no rule beside the redirect where the session holds no reset`() =
        runTest {
            givenTheStepAnswered<ResetPasswordChoiceFlowResource>()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

            val result = controller.getChoiceConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.passwordRules)
        }
}
