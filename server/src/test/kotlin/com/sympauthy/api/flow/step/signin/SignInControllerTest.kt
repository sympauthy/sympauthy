package com.sympauthy.api.flow.step.signin

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.step.linkprovider.manager.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.flow.step.linkprovider.model.InteractiveFlowSessionStepLinkProvider
import com.sympauthy.business.flow.step.passwordreset.manager.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signin.manager.SignInInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.config.model.EnabledUrlsConfig
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.util.Optional
import java.util.UUID

@ExtendWith(MockKExtension::class)
class SignInControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var signInManager: SignInInteractiveFlowStepManager

    @MockK
    lateinit var passwordResetManager: PasswordResetInteractiveFlowStepManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowStepManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @MockK
    lateinit var uncheckedUrlsConfig: EnabledUrlsConfig

    private val controller by lazy {
        SignInController(
            claimManager, signInManager, passwordResetManager, passwordManager, providerManager,
            providerClaimsManager, authorizationManager, linkProviderManager, userManager,
            pageUriMapper, collectableClaimResourceMapper,
            interactiveAuthFlowSessionControllerUtil, uncheckedUrlsConfig
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    /** Where a session stands while nobody is signed in to it and it establishes its account by signing in. */
    private val signingIn = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT)

    /** Where a session stands while it establishes its account by signing up. */
    private val signingUp = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_UP, InteractiveFlowStepPage.SignUp)

    /** Where a session stands while a re-authentication names [userId] as the account to prove. */
    private fun reauthenticating(userId: UUID) = InteractiveFlowCurrentStep(
        InteractiveFlowStep.REAUTHENTICATION,
        InteractiveFlowStepPage.SignIn(userId = userId, signUpAllowed = false, passwordResetAllowed = false)
    )

    /** [session] holds no account and no re-authentication, and establishes its account by [establishingStep]. */
    private fun acceptingAnyUser(establishingStep: InteractiveFlowStep, vararg stepsInFront: InteractiveFlowStep) {
        every { session.userId } returns null
        every { session.steps } returns listOf(
            *stepsInFront, establishingStep, InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION
        )
    }

    @Test
    fun `getSignInConfiguration - Publishes no password rule, since none holds at sign-in`() = runTest {
        every { signInManager.signInEnabled } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpAllowed(session) } returns false
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration(signingIn)

        assertNotNull(result.password, "signing in with a password is offered")
        assertNull(result.password?.passwordRules)
        assertNull(result.linkProvider)
    }

    @Test
    fun `getSignInConfiguration - Serves the plain sign-in while a password reset waits for its code`() = runTest {
        val signUpUri = URI.create("https://flow.example.com/sign-up?state=encoded-state")
        val resetUri = URI.create("https://flow.example.com/reset?state=encoded-state")
        acceptingAnyUser(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.PASSWORD_RESET,
            InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
            InteractiveFlowStep.PASSWORD_RESET_CHOICE
        )
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpAllowed(session) } returns true
        every { flow.signUpUri } returns signUpUri
        coEvery { pageUriMapper.getSignUpRedirectUri(session, flow) } returns signUpUri
        every { passwordResetManager.isOffered(flow) } returns true
        coEvery { pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow) } returns resetUri

        val result = getSignInConfiguration(
            InteractiveFlowCurrentStep(
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION, InteractiveFlowStepPage.ResetPasswordValidate
            )
        )

        assertEquals(signUpUri.toString(), result.signUpRedirectUrl)
        assertEquals(resetUri.toString(), result.resetPasswordRedirectUrl)
        assertNull(result.linkProvider)
    }

    @Test
    fun `getSignInConfiguration - Serves the sign-up the flow declares no page for as the sign-in`() = runTest {
        acceptingAnyUser(InteractiveFlowStep.SIGN_UP)
        every { flow.signUpUri } returns null
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpAllowed(session) } returns true
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration(signingUp)

        assertNull(result.redirectUrl)
        assertNull(result.signUpRedirectUrl, "no sign-up page is declared to link to")
    }

    @Test
    @Suppress("MaxLineLength")
    fun `getSignInConfiguration - Redirects a session establishing its account by signing up to the sign-up page`() =
        runTest {
            val redirect = SignInFlowResource(redirectUrl = "https://flow.example.com/sign-up?state=encoded-state")
            acceptingAnyUser(InteractiveFlowStep.SIGN_UP)
            every { flow.signUpUri } returns URI.create("https://flow.example.com/sign-up")

            val result = getSignInConfiguration(signingUp, redirect = redirect)

            assertSame(redirect, result)
        }

    @Test
    fun `getSignInConfiguration - Redirects where the session holds an account and no sign-in step is presented`() =
        runTest {
            val redirect = SignInFlowResource(redirectUrl = "https://flow.example.com/mfa?state=encoded-state")
            every { session.userId } returns UUID.randomUUID()

            val result = getSignInConfiguration(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStepPage.MfaSelectionForChallenge
                ),
                redirect = redirect
            )

            assertSame(redirect, result)
        }

    @Test
    fun `getSignInConfiguration - Offers only the methods of the account a gate names, and the provider it links`() =
        runTest {
            val userId = UUID.randomUUID()
            val user = mockk<User> { every { id } returns userId }
            val linkTarget = mockk<EnabledProvider> {
                every { id } returns "target"
                every { name } returns "Target"
            }
            coEvery { userManager.findById(userId) } returns user
            every { signInManager.signInEnabled } returns true
            coEvery { passwordManager.hasPassword(user) } returns true
            every { claimManager.listIdentifierClaims() } returns emptyList()
            every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
            coEvery { providerManager.listEnabledProviders() } returns listOf(linkTarget)
            coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
            every { session.steps } returns listOf(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            )
            every { session.completedSteps } returns emptyList()
            coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
                InteractiveFlowSessionStepLinkProvider(UUID.randomUUID(), providerId = "target", subject = "subject")

            val result = getSignInConfiguration(reauthenticating(userId))

            assertNotNull(result.password, "the account's password is offered")
            assertNull(result.providers, "no provider is linked to the account")
            assertNull(result.signUpRedirectUrl)
            assertNull(result.resetPasswordRedirectUrl)
            assertEquals(LinkProviderReferenceResource(id = "target", name = "Target"), result.linkProvider)
        }

    @Test
    fun `getSignInConfiguration - Names no provider once the link ahead has resolved`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> { every { id } returns userId }
        coEvery { userManager.findById(userId) } returns user
        every { signInManager.signInEnabled } returns true
        coEvery { passwordManager.hasPassword(user) } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
        every { session.steps } returns
            listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION)

        val result = getSignInConfiguration(reauthenticating(userId))

        assertNull(result.linkProvider)
    }

    /**
     * Run the step's `GET` on [session] standing where [current] says, and answer the configuration it is served,
     * or [redirect] where it is not served.
     */
    private suspend fun getSignInConfiguration(
        current: InteractiveFlowCurrentStep?,
        redirect: SignInFlowResource? = null
    ): SignInFlowResource {
        if (redirect == null) {
            coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
            coEvery {
                interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(session, current, "encoded-state", any())
            } returns null
        }
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithCurrentStepThenRunAndRedirect<SignInFlowResource, SignInFlowResource>(
                    eq("encoded-state"), any(), any(), any(), any()
                )
        } coAnswers {
            val run = arg<
                suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) ->
                SignInFlowResource?
                >(2)
            val mapResultToResource = arg<suspend (SignInFlowResource) -> SignInFlowResource>(4)
            run(session, flow, current)?.let { mapResultToResource(it) } ?: redirect!!
        }
        return controller.getSignInConfiguration(StateAuthentication("encoded-state"), observedRequestOf(), httpRequest)
    }
}
