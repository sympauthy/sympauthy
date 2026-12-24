package com.sympauthy.api.flow.step.signin

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.flow.CollectableClaimResourceMapper
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.PasskeyResourceMapper
import com.sympauthy.api.flow.ProviderResourceMapper
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.passkey.PasskeyRequestOptions
import com.sympauthy.business.flow.step.linkprovider.InteractiveFlowSessionStepLinkProvider
import com.sympauthy.business.flow.step.linkprovider.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.flow.step.passwordreset.PasswordResetInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signin.SignInInteractiveFlowStepManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
    lateinit var providerResourceMapper: ProviderResourceMapper

    private val controller by lazy {
        SignInController(
            claimManager, signInManager, passwordResetManager, passwordManager, providerManager,
            providerClaimsManager, authorizationManager, linkProviderManager, userManager,
            pageUriMapper, collectableClaimResourceMapper, providerResourceMapper, PasskeyResourceMapper(),
            interactiveAuthFlowSessionControllerUtil
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    /** Where a session stands while nobody is signed in to it and it establishes its account by signing in. */
    private val signingIn = InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, session)

    /** Where a session stands while it establishes its account by signing up. */
    private val signingUp =
        InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_UP, InteractiveFlowStepPage.SignUp, session)

    /** Where a session stands while a re-authentication names [userId] as the account to prove. */
    private fun reauthenticating(userId: UUID) = InteractiveFlowCurrentStep(
        InteractiveFlowStep.REAUTHENTICATION,
        InteractiveFlowStepPage.SignIn(userId = userId, signUpAllowed = false, passwordResetAllowed = false),
        session
    )

    @Test
    fun `getSignInConfiguration - Publish no password rule, since none holds at sign-in`() = runTest {
        every { signInManager.signInEnabled } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpOffered(session, flow) } returns false
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration(signingIn)

        assertNotNull(result.password, "signing in with a password is offered")
        assertNull(result.password?.passwordRules)
        assertNull(result.linkProvider)
    }

    @Test
    fun `getSignInConfiguration - Serve the plain sign-in while a password reset waits for its code`() = runTest {
        val signUpUri = URI.create("https://flow.example.com/sign-up?state=encoded-state")
        val resetUri = URI.create("https://flow.example.com/reset?state=encoded-state")
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpOffered(session, flow) } returns true
        coEvery { pageUriMapper.getSignUpRedirectUri(session, flow) } returns signUpUri
        every { passwordResetManager.isOffered(flow) } returns true
        coEvery { pageUriMapper.getResetPasswordRedirectUriOrNull(session, flow) } returns resetUri

        val result = getSignInConfiguration(
            InteractiveFlowCurrentStep(
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION, InteractiveFlowStepPage.ResetPasswordValidate, session
            )
        )

        assertEquals(signUpUri.toString(), result.signUpRedirectUrl)
        assertEquals(resetUri.toString(), result.resetPasswordRedirectUrl)
        assertNull(result.linkProvider)
    }

    @Test
    fun `getSignInConfiguration - Serve the sign-up the flow declares no page for as the sign-in`() = runTest {
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpOffered(session, flow) } returns false

        val result = getSignInConfiguration(signingUp)

        assertNull(result.redirectUrl)
        assertNull(result.signUpRedirectUrl, "no sign-up page is declared to link to")
    }

    @Test
    fun `getSignInConfiguration - Link to no password reset on the sign-up the flow declares no page for`() = runTest {
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpOffered(session, flow) } returns false

        val result = getSignInConfiguration(signingUp)

        assertNull(result.resetPasswordRedirectUrl)
        coVerify(exactly = 0) { pageUriMapper.getResetPasswordRedirectUriOrNull(any(), any()) }
    }

    @Test
    fun `getSignInConfiguration - Link to no sign-up page the end-user is not offered`() = runTest {
        every { signInManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { authorizationManager.isSignUpOffered(session, flow) } returns false
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration(signingIn)

        assertNull(result.signUpRedirectUrl)
        coVerify(exactly = 0) { pageUriMapper.getSignUpRedirectUri(any(), any()) }
    }

    @Test
    fun `getSignInConfiguration - Offer only the methods of the account a gate names, and the provider it links`() =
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
    fun `getSignInConfiguration - Prove an account a gate names with its passkey alone`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> { every { id } returns userId }
        coEvery { userManager.findById(userId) } returns user
        every { signInManager.signInEnabled } returns true
        coEvery { passwordManager.hasPassword(user) } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
        every { session.steps } returns listOf(InteractiveFlowStep.REAUTHENTICATION)
        val options = PasskeyRequestOptions(
            challenge = byteArrayOf(1, 2, 3),
            rpId = "example.com",
            allowedCredentialIds = listOf(byteArrayOf(4, 5))
        )

        val result = getSignInConfiguration(reauthenticating(userId), options)

        assertNull(result.password)
        assertNull(result.providers)
        assertEquals("AQID", result.passkey?.challenge)
        assertEquals(listOf("BAU"), result.passkey?.allowCredentials?.map { it.id })
    }

    @Test
    fun `getSignInConfiguration - Name no provider once the link ahead has resolved`() = runTest {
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
     * Run the step's `GET` on [session] standing where [current] says, the route being served there, and answer the
     * configuration it is served.
     */
    private suspend fun getSignInConfiguration(
        current: InteractiveFlowCurrentStep,
        passkeyOptions: PasskeyRequestOptions? = null
    ): SignInFlowResource {
        coEvery { signInManager.getPasskeyRequestOptionsOrNull(session, any()) } returns passkeyOptions
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(session, current, "encoded-state", any())
        } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<SignInFlowResource, SignInFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.SIGN_IN), any(), any(), any()
                )
        } coAnswers {
            val run = arg<
                suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
                SignInFlowResource?
                >(3)
            val mapResultToResource = arg<suspend (SignInFlowResource) -> SignInFlowResource>(5)
            mapResultToResource(run(session, flow, current)!!)
        }
        return controller.getSignInConfiguration(StateAuthentication("encoded-state"), observedRequestOf(), httpRequest)
    }
}
