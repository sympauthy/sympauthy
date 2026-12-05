package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.resource.LinkProviderReferenceResource
import com.sympauthy.api.flow.resource.SignInFlowResource
import com.sympauthy.api.mapper.InteractiveFlowStepUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.link.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSessionLinkProvider
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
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
import io.mockk.coVerify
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
import java.util.*

@ExtendWith(MockKExtension::class)
class SignInControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var passwordFlowManager: InteractiveAuthFlowSessionPasswordManager

    @MockK
    lateinit var passwordResetManager: InteractiveAuthFlowSessionPasswordResetManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var linkProviderManager: InteractiveFlowSessionLinkProviderManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var stepUriMapper: InteractiveFlowStepUriMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @MockK
    lateinit var uncheckedUrlsConfig: EnabledUrlsConfig

    private val controller by lazy {
        SignInController(
            claimManager, passwordFlowManager, passwordResetManager, passwordManager, providerManager,
            providerClaimsManager, interactiveAuthFlowSessionManager, oauth2Manager, linkProviderManager, userManager,
            stepUriMapper, collectableClaimResourceMapper,
            interactiveAuthFlowSessionControllerUtil, uncheckedUrlsConfig
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    /** Where a session the authorization drives stands while nobody is signed in to it. */
    private val signingIn =
        InteractiveFlowCurrentStep(InteractiveFlowPurpose.OAUTH2_AUTHORIZE, SIGN_IN_ANY_ACCOUNT)

    /** Where a session stands while a re-authentication names [userId] as the account to prove. */
    private fun reauthenticating(userId: UUID) = InteractiveFlowCurrentStep(
        InteractiveFlowPurpose.REAUTHENTICATION,
        InteractiveFlowStep.SignIn(userId = userId, signUpAllowed = false, passwordResetAllowed = false)
    )

    @Test
    fun `getSignInConfiguration - Publishes no password rule, since none holds at sign-in`() = runTest {
        every { passwordFlowManager.signInEnabled } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns false
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration(signingIn)

        assertNotNull(result.password, "signing in with a password is offered")
        assertNull(result.password?.passwordRules)
        assertNull(result.linkProvider)
        coVerify(exactly = 0) { oauth2Manager.fetchOAuth2(any()) }
    }

    @Test
    fun `getSignInConfiguration - Serves the plain sign-in while a password reset waits for its code`() = runTest {
        val signUpUri = URI.create("https://flow.example.com/sign-up?state=encoded-state")
        val resetUri = URI.create("https://flow.example.com/reset?state=encoded-state")
        every { session.userId } returns null
        every { session.purposes } returns
            listOf(InteractiveFlowPurpose.PASSWORD_RESET, InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        coEvery { oauth2Manager.fetchOAuth2(session) } returns
            mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        every { passwordFlowManager.signInEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns true
        every { flow.signUpUri } returns signUpUri
        coEvery { stepUriMapper.getSignUpRedirectUri(session, flow) } returns signUpUri
        every { passwordResetManager.isOffered(flow) } returns true
        coEvery { stepUriMapper.getResetPasswordRedirectUriOrNull(session, flow) } returns resetUri

        val result = getSignInConfiguration(
            InteractiveFlowCurrentStep(InteractiveFlowPurpose.PASSWORD_RESET, InteractiveFlowStep.ResetPasswordValidate)
        )

        assertEquals(signUpUri.toString(), result.signUpRedirectUrl)
        assertEquals(resetUri.toString(), result.resetPasswordRedirectUrl)
        assertNull(result.linkProvider)
    }

    @Test
    fun `getSignInConfiguration - Redirects where the session holds an account and no sign-in step is presented`() =
        runTest {
            val redirect = SignInFlowResource(redirectUrl = "https://flow.example.com/mfa?state=encoded-state")
            every { session.userId } returns UUID.randomUUID()

            val result = getSignInConfiguration(
                InteractiveFlowCurrentStep(
                    InteractiveFlowPurpose.MFA_CHALLENGE, InteractiveFlowStep.MfaSelectionForChallenge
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
            every { passwordFlowManager.signInEnabled } returns true
            coEvery { passwordManager.hasPassword(user) } returns true
            every { claimManager.listIdentifierClaims() } returns emptyList()
            every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
            coEvery { providerManager.listEnabledProviders() } returns listOf(linkTarget)
            coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
            every { session.purposes } returns listOf(
                InteractiveFlowPurpose.REAUTHENTICATION,
                InteractiveFlowPurpose.LINK_PROVIDER,
                InteractiveFlowPurpose.OAUTH2_AUTHORIZE
            )
            every { session.completedPurposes } returns emptyList()
            coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
                InteractiveFlowSessionLinkProvider(UUID.randomUUID(), providerId = "target", subject = "subject")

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
        every { passwordFlowManager.signInEnabled } returns true
        coEvery { passwordManager.hasPassword(user) } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
        every { session.purposes } returns
            listOf(InteractiveFlowPurpose.CONFIRM, InteractiveFlowPurpose.REAUTHENTICATION)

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
            coEvery { stepUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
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
