package com.sympauthy.api.flow.step.passwordreset

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.resource.CollectableClaimResource
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpRequest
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
import java.util.*

@ExtendWith(MockKExtension::class)
class PasswordResetControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        PasswordResetController(
            claimManager, passwordResetManager, collectableClaimResourceMapper, pageUriMapper,
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(
        InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStepPage.ResetPassword
    )
    private val redirectUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.of(Locale.FRENCH) }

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

    @Test
    fun `getResetPasswordConfiguration - Publishes the identifier claims while the session may take any account`() =
        runTest {
            givenTheStepAnswered<ResetPasswordFlowResource>()
            every { session.userId } returns null
            every { session.steps } returns listOf(InteractiveFlowStep.SIGN_IN)
            val identifierClaims = listOf(mockk<EnabledClaim>())
            val resources = listOf(mockk<CollectableClaimResource>())
            every { claimManager.listIdentifierClaims() } returns identifierClaims
            every { collectableClaimResourceMapper.toResources(identifierClaims, Locale.FRENCH) } returns resources
            coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns
                URI.create("https://auth.example.com/api/v1/flow/cancel?state=encoded-state")
            coEvery {
                interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                    session, current, "encoded-state", InteractiveFlowStep.PASSWORD_RESET
                )
            } returns null

            val result = controller.getResetPasswordConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertEquals(resources, result.identifierClaims)
            assertEquals("https://auth.example.com/api/v1/flow/cancel?state=encoded-state", result.cancelUrl)
            assertNull(result.redirectUrl)
        }

    @Test
    fun `getResetPasswordConfiguration - Publishes no claim beside the redirect once the session holds an account`() =
        runTest {
            givenTheStepAnswered<ResetPasswordFlowResource>()
            every { session.userId } returns UUID.randomUUID()

            val result = controller.getResetPasswordConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertEquals(redirectUri.toString(), result.redirectUrl)
            assertNull(result.identifierClaims)
        }
}
