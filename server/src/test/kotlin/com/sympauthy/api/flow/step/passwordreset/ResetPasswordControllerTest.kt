package com.sympauthy.api.flow.step.passwordreset

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
import com.sympauthy.api.flow.resource.PasswordRuleResource
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.PasswordRule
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
import com.sympauthy.api.flow.step.passwordresetchoice.ResetPasswordChoiceFlowResource as Choice
import com.sympauthy.api.flow.step.passwordresetvalidation.ResetPasswordValidationFlowResource as Validation

@ExtendWith(MockKExtension::class)
class ResetPasswordControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var passwordResetFlowManager: InteractiveAuthFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordResetManager: InteractiveFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        ResetPasswordController(
            claimManager, passwordResetFlowManager, passwordResetManager, passwordManager, validationCodeManager,
            collectableClaimResourceMapper, PasswordRuleResourceMapper(), pageUriMapper,
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val redirectUri = URI.create("https://flow.example.com/reset/code?state=encoded-state")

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
    fun `getChoiceConfiguration - Publishes the password rules once a code proved the account`() = runTest {
        givenTheStepAnswered<Choice>()
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(LocalDateTime.now())
        every { passwordManager.getPasswordRules() } returns
            listOf(PasswordRule.MinLength(15), PasswordRule.MaxLength(128))
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null

        val result = controller.getChoiceConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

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
    fun `getChoiceConfiguration - Publishes no rule beside the redirect before a code proved the account`() =
        runTest {
            givenTheStepAnswered<Choice>()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = null)

            val result = controller.getChoiceConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.passwordRules)
        }

    @Test
    fun `getValidationConfiguration - Publishes the configured code length beside the login`() = runTest {
        givenTheStepAnswered<Validation>()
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
            givenTheStepAnswered<Validation>()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns null

            val result =
                controller.getValidationConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.codeLength)
        }
}
