package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.ClientReferenceResourceMapper
import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
import com.sympauthy.api.flow.resource.PasswordRuleResource
import com.sympauthy.api.mapper.InteractiveFlowStepUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.reset.manager.InteractiveFlowSessionPasswordResetManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.PasswordRule
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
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
import com.sympauthy.api.flow.resource.ResetPasswordChoiceFlowResource as Choice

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
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var clientMapper: ClientReferenceResourceMapper

    @MockK
    lateinit var stepUriMapper: InteractiveFlowStepUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        ResetPasswordController(
            claimManager, passwordResetFlowManager, passwordResetManager, passwordManager,
            collectableClaimResourceMapper, clientMapper, PasswordRuleResourceMapper(), stepUriMapper,
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val userId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val redirectUri = URI.create("https://flow.example.com/reset/code?state=encoded-state")

    private fun givenTheStepAnswered() {
        every { passwordResetFlowManager.checkOffered(flow) } returns Unit
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<Choice, Choice>(eq("encoded-state"), any(), any(), any(), any())
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> Choice?>(2)
            val mapRedirectUriToResource = arg<suspend (URI) -> Choice>(3)
            val mapResultToResource = arg<suspend (Choice) -> Choice>(4)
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
        givenTheStepAnswered()
        every { session.userId } returns userId
        coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(LocalDateTime.now())
        every { passwordManager.getPasswordRules() } returns
            listOf(PasswordRule.MinLength(15), PasswordRule.MaxLength(128))
        coEvery { clientMapper.toResourceOrNull(session) } returns null
        coEvery { stepUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null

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
            givenTheStepAnswered()
            coEvery { passwordResetManager.fetchPasswordResetOrNull(session) } returns reset(codeProvenDate = null)

            val result = controller.getChoiceConfiguration(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.passwordRules)
        }
}
