package com.sympauthy.api.flow.step.signup

import com.sympauthy.api.CollectedClaimUpdateMapper
import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.flow.CollectableClaimResourceMapper
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasswordRuleResource
import com.sympauthy.api.flow.PasswordRuleResourceMapper
import com.sympauthy.api.flow.ProviderResource
import com.sympauthy.api.flow.ProviderResourceMapper
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimUpdate
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signup.SignUpInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.SessionInvitationClaims
import com.sympauthy.business.invitation.LockedClaim
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.password.PasswordRule
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpRequest
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.util.Optional

@ExtendWith(MockKExtension::class)
class SignUpControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var signUpManager: SignUpInteractiveFlowStepManager

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var collectedClaimUpdateMapper: CollectedClaimUpdateMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var providerResourceMapper: ProviderResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        SignUpController(
            claimManager, signUpManager, passwordResetManager, passwordManager, providerManager,
            authorizationManager, pageUriMapper, collectedClaimUpdateMapper, collectableClaimResourceMapper,
            PasswordRuleResourceMapper(), providerResourceMapper, interactiveAuthFlowSessionControllerUtil
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, session)
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    private val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()

    private val signInUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")

    /**
     * Stubs what the sign-up step reads for a person with no account yet, on a session establishing its account by
     * [establishingStep], whether or not [passwordEnabled] offers them a password, with the [providers] enabled and
     * whether [resetOffered] offers a password reset.
     */
    private fun givenTheSignUpStep(
        passwordEnabled: Boolean,
        establishingStep: InteractiveFlowStep = InteractiveFlowStep.SIGN_IN,
        providers: List<EnabledProvider> = emptyList(),
        resetOffered: Boolean = false
    ) {
        every { session.steps } returns listOf(
            establishingStep, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION
        )
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coJustRun { authorizationManager.checkInvitationEnabled(session, oauth2) }
        coEvery { authorizationManager.isSignUpAllowed(oauth2) } returns true
        every { signUpManager.passwordSignUpEnabled } returns passwordEnabled
        coEvery { providerManager.listEnabledProviders() } returns providers
        every { passwordResetManager.isOffered(session, flow) } returns resetOffered
        if (establishingStep == InteractiveFlowStep.SIGN_IN) {
            coEvery { pageUriMapper.getSignInRedirectUri(session, flow) } returns signInUri
        }
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        givenTheSignUpStepIsRun()
    }

    private fun givenTheSignUpStepIsRun() {
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<SignUpFlowResource, SignUpFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.SIGN_UP), any(), any(), any()
                )
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
            SignUpFlowResource?>(3)
            val mapResultToResource = arg<suspend (SignUpFlowResource) -> SignUpFlowResource>(5)
            mapResultToResource(run(session, flow, current)!!)
        }
    }

    @Test
    fun `getSignUpConfiguration - Refuse an invitation its audience no longer enables before reading the sign-up`() =
        runTest {
            givenTheSignUpStepIsRun()
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
            coEvery {
                authorizationManager.checkInvitationEnabled(session, oauth2)
            } throws businessExceptionOf("invitation.disabled")

            val exception = assertThrows<BusinessException> {
                controller.getSignUpConfiguration(
                    StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
                )
            }

            assertEquals("invitation.disabled", exception.detailsId)
            coVerify(exactly = 0) { authorizationManager.isSignUpAllowed(any()) }
        }

    @Test
    fun `getSignUpConfiguration - Publish the password rules beside the identifier claims`() = runTest {
        givenTheSignUpStep(passwordEnabled = true)
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { authorizationManager.listInvitationClaims(session, oauth2, emptyList()) } returns
            SessionInvitationClaims.NONE
        every {
            collectableClaimResourceMapper.toResources(emptyList(), any(), emptyList(), emptyList())
        } returns emptyList()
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
    fun `getSignUpConfiguration - Publish no password configuration while signing up with one is disabled`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertNull(result.password)
        }

    @Test
    fun `getSignUpConfiguration - Offer the enabled providers while signing up with a password is disabled`() =
        runTest {
            val provider = mockk<EnabledProvider>()
            val resource = ProviderResource(id = "example", name = "Example", authorizeUrl = "https://example.com")
            givenTheSignUpStep(passwordEnabled = false, providers = listOf(provider))
            coEvery { providerResourceMapper.toResources(listOf(provider), session) } returns listOf(resource)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertEquals(listOf(resource), result.providers)
        }

    @Test
    fun `getSignUpConfiguration - Offer no provider where none is enabled`() = runTest {
        givenTheSignUpStep(passwordEnabled = false)

        val result = controller.getSignUpConfiguration(
            StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
        )

        assertNull(result.providers)
        coVerify(exactly = 0) { providerResourceMapper.toResources(any(), any()) }
    }

    @Test
    fun `getSignUpConfiguration - Link to the password reset where the flow offers one`() = runTest {
        val resetUri = URI.create("https://flow.example.com/reset?state=encoded-state")
        givenTheSignUpStep(passwordEnabled = false, resetOffered = true)
        coEvery { pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow) } returns resetUri

        val result = controller.getSignUpConfiguration(
            StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
        )

        assertEquals(resetUri.toString(), result.resetPasswordRedirectUrl)
    }

    @Test
    fun `getSignUpConfiguration - Link to no password reset where the flow offers none`() = runTest {
        givenTheSignUpStep(passwordEnabled = false)

        val result = controller.getSignUpConfiguration(
            StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
        )

        assertNull(result.resetPasswordRedirectUrl)
        coVerify(exactly = 0) { pageUriMapper.getResetPasswordRedirectUriOrNull(any(), any()) }
    }

    @Test
    fun `getSignUpConfiguration - Link back to the sign-in where the session establishes its account by signing in`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false, establishingStep = InteractiveFlowStep.SIGN_IN)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertEquals(signInUri.toString(), result.signInRedirectUrl)
        }

    @Test
    fun `getSignUpConfiguration - Link to no sign-in where the session establishes its account by signing up`() =
        runTest {
            givenTheSignUpStep(passwordEnabled = false, establishingStep = InteractiveFlowStep.SIGN_UP)

            val result = controller.getSignUpConfiguration(
                StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
            )

            assertNull(result.signInRedirectUrl)
            coVerify(exactly = 0) { pageUriMapper.getSignInRedirectUri(any(), any()) }
        }

    @Test
    fun `signUp - Hold the identifier claims to the values the invitation locks`() = runTest {
        val observedRequest = observedRequestOf()
        val input = SignUpInputResource(password = "s3cret").apply {
            claims = mapOf("email" to "other@example.com")
        }
        val identifierClaims = listOf(mockk<EnabledClaim>())
        val lockedClaims = listOf(mockk<LockedClaim>())
        val updates = listOf(mockk<CollectedClaimUpdate>())
        every { claimManager.listIdentifierClaims() } returns identifierClaims
        coEvery { authorizationManager.listLockedClaims(session, identifierClaims) } returns lockedClaims
        every { collectedClaimUpdateMapper.toUpdates(input.claims, lockedClaims) } returns updates
        coEvery { signUpManager.signUpWithClaimsAndPassword(session, updates, "s3cret", observedRequest) } returns
            session
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect<SimpleFlowResource>(
                eq("encoded-state"), observedRequest, eq(InteractiveFlowRoute.SIGN_UP), any(), any()
            )
        } coAnswers {
            val update = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
            InteractiveFlowSession>(3)
            assertSame(session, update(session, flow, current))
            SimpleFlowResource("https://client.example.com/callback")
        }

        controller.signUp(StateAuthentication("encoded-state"), observedRequest, input)
    }
}
