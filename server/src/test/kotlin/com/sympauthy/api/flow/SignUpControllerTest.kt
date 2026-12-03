package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.mapper.PasswordRuleResourceMapper
import com.sympauthy.api.flow.resource.PasswordRuleResource
import com.sympauthy.api.flow.resource.SignUpFlowResource
import com.sympauthy.api.flow.resource.SignUpInputResource
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.mapper.CollectedClaimUpdateMapper
import com.sympauthy.api.mapper.InteractiveFlowStepUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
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
import java.util.*

@ExtendWith(MockKExtension::class)
class SignUpControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var passwordFlowManager: InteractiveAuthFlowSessionPasswordManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var stepUriMapper: InteractiveFlowStepUriMapper

    @MockK
    lateinit var collectedClaimUpdateMapper: CollectedClaimUpdateMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        SignUpController(
            claimManager, passwordFlowManager, passwordManager, interactiveAuthFlowSessionManager, oauth2Manager,
            stepUriMapper, collectedClaimUpdateMapper, collectableClaimResourceMapper, PasswordRuleResourceMapper(),
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    /**
     * Stubs what the sign-up step reads for a person with no account yet, on a flow started without an invitation,
     * whether or not [passwordEnabled] offers them a password.
     */
    private fun givenTheSignUpStep(passwordEnabled: Boolean) {
        every { session.userId } returns null
        every { session.purposes } returns listOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns true
        every { passwordFlowManager.signUpEnabled } returns passwordEnabled
        coEvery { oauth2Manager.fetchOAuth2(session) } returns
            mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        coEvery { stepUriMapper.getSignInRedirectUri(session, flow) } returns
            URI.create("https://flow.example.com/sign-in?state=encoded-state")
        coEvery { stepUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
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
    fun `signUp - Asks no lock of a session already signed up, and leaves a repeated post to the sign-up`() =
        runTest {
            val signedUp = mockk<OnGoingInteractiveFlowSession> { every { userId } returns UUID.randomUUID() }
            val observedRequest = observedRequestOf()
            val input = SignUpInputResource(password = "s3cret").apply {
                claims = mapOf("email" to "other@example.com")
            }
            every { collectedClaimUpdateMapper.toUpdates(input.claims, emptyList()) } returns emptyList()
            coEvery {
                passwordFlowManager.signUpWithClaimsAndPassword(signedUp, emptyList(), "s3cret", observedRequest)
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
