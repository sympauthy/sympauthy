package com.sympauthy.api.flow.step.signup

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
import com.sympauthy.api.flow.resource.PasswordRuleResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.mapper.CollectedClaimUpdateMapper
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.signup.manager.InteractiveFlowSessionSignUpManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.password.model.PasswordRule
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpRequest
import io.mockk.coEvery
import io.mockk.coVerify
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
import java.util.Optional
import java.util.UUID

@ExtendWith(MockKExtension::class)
class SignUpControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var signUpManager: InteractiveFlowSessionSignUpManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var collectedClaimUpdateMapper: CollectedClaimUpdateMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        SignUpController(
            claimManager, signUpManager, passwordManager, interactiveAuthFlowSessionManager, pageUriMapper,
            collectedClaimUpdateMapper, collectableClaimResourceMapper, PasswordRuleResourceMapper(),
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    private val signInUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")

    /**
     * Stubs what the sign-up step reads for a person with no account yet, on a session establishing its account by
     * [establishingStep], whether or not [passwordEnabled] offers them a password.
     */
    private fun givenTheSignUpStep(
        passwordEnabled: Boolean,
        establishingStep: InteractiveFlowStep = InteractiveFlowStep.SIGN_IN
    ) {
        every { session.userId } returns null
        every { session.steps } returns listOf(
            establishingStep, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION
        )
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns true
        every { signUpManager.signUpEnabled } returns passwordEnabled
        if (establishingStep == InteractiveFlowStep.SIGN_IN) {
            coEvery { pageUriMapper.getSignInRedirectUri(session, flow) } returns signInUri
        }
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<SignUpFlowResource, SignUpFlowResource>(
                    eq("encoded-state"), any(), any(), any(), any()
                )
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> SignUpFlowResource?>(2)
            val mapResultToResource = arg<suspend (SignUpFlowResource) -> SignUpFlowResource>(4)
            mapResultToResource(run(session, flow)!!)
        }
    }

    @Test
    fun `getSignUpConfiguration - Publishes the password rules beside the identifier claims`() = runTest {
        givenTheSignUpStep(passwordEnabled = true)
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.listLockedClaims(session, emptyList()) } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any(), emptyList()) } returns emptyList()
        every { passwordManager.getPasswordRules() } returns
            listOf(PasswordRule.MinLength(15), PasswordRule.MaxLength(128))

        val result = controller.getSignUpConfiguration(
            StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
        )

        assertEquals(
            listOf(
                PasswordRuleResource(code = "min_length", type = "integer", value = 15),
                PasswordRuleResource(code = "max_length", type = "integer", value = 128)
            ),
            result.password?.passwordRules
        )
    }

    @Test
    fun `getSignUpConfiguration - Publishes no password configuration while signing up with one is disabled`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertNull(result.password)
        }

    @Test
    fun `getSignUpConfiguration - Links back to the sign-in where the session establishes its account by signing in`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false, establishingStep = InteractiveFlowStep.SIGN_IN)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertEquals(signInUri.toString(), result.signInRedirectUrl)
        }

    @Test
    fun `getSignUpConfiguration - Links to no sign-in where the session establishes its account by signing up`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false, establishingStep = InteractiveFlowStep.SIGN_UP)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertNull(result.signInRedirectUrl)
            coVerify(exactly = 0) { pageUriMapper.getSignInRedirectUri(any(), any()) }
        }

    @Test
    fun `signUp - Asks no lock of a session already signed up, and leaves a repeated post to the sign-up`() =
        runTest {
            val signedUp = mockk<OnGoingInteractiveFlowSession> { every { userId } returns UUID.randomUUID() }
            val observedRequest = observedRequestOf()
            val input = SignUpInputResource(password = "s3cret").apply {
                claims = mapOf("email" to "other@example.com")
            }
            every { collectedClaimUpdateMapper.toUpdates(input.claims, emptyList()) } returns emptyList()
            coEvery {
                signUpManager.signUpWithClaimsAndPassword(signedUp, emptyList(), "s3cret", observedRequest)
            } returns signedUp
            coEvery {
                interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect<SimpleFlowResource>(
                    eq("encoded-state"), observedRequest, any(), any()
                )
            } coAnswers {
                val update = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> InteractiveFlowSession>(2)
                update(signedUp, flow)
                SimpleFlowResource("https://client.example.com/callback")
            }

            controller.signUp(StateAuthentication("encoded-state"), observedRequest, input)

            coVerify(exactly = 0) { interactiveAuthFlowSessionManager.listLockedClaims(any(), any()) }
        }
}
