package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.ClientReferenceResourceMapper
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
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSessionLinkProvider
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.InteractiveFlowSessionReauthentication
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.flow.reauth.manager.InteractiveFlowSessionReauthenticationManager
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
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
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var reauthenticationManager: InteractiveFlowSessionReauthenticationManager

    @MockK
    lateinit var linkProviderManager: InteractiveFlowSessionLinkProviderManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var stepUriMapper: InteractiveFlowStepUriMapper

    @MockK
    lateinit var collectableClaimResourceMapper: CollectableClaimResourceMapper

    @MockK
    lateinit var clientMapper: ClientReferenceResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @MockK
    lateinit var uncheckedUrlsConfig: EnabledUrlsConfig

    private val controller by lazy {
        SignInController(
            claimManager, passwordFlowManager, passwordResetManager, passwordManager, providerManager,
            providerClaimsManager, engine, interactiveAuthFlowSessionManager, oauth2Manager, reauthenticationManager,
            linkProviderManager, userManager, stepUriMapper, collectableClaimResourceMapper, clientMapper,
            interactiveAuthFlowSessionControllerUtil, uncheckedUrlsConfig
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    @Test
    fun `getSignInConfiguration - Publishes no password rule, since none holds at sign-in`() = runTest {
        coEvery { engine.isCurrentPurpose(session, InteractiveFlowPurpose.REAUTHENTICATION) } returns false
        every { session.userId } returns null
        every { session.purposes } returns listOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        coEvery { oauth2Manager.fetchOAuth2(session) } returns
            mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        every { passwordFlowManager.signInEnabled } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns false
        every { passwordResetManager.isOffered(flow) } returns false

        val result = getSignInConfiguration()

        assertNotNull(result.password, "signing in with a password is offered")
        assertNull(result.password?.passwordRules)
        assertNull(result.linkProvider)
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
            coEvery { engine.isCurrentPurpose(session, InteractiveFlowPurpose.REAUTHENTICATION) } returns true
            coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
                InteractiveFlowSessionReauthentication(sessionId = UUID.randomUUID(), userId = userId)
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

            val result = getSignInConfiguration()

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
        coEvery { engine.isCurrentPurpose(session, InteractiveFlowPurpose.REAUTHENTICATION) } returns true
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionReauthentication(sessionId = UUID.randomUUID(), userId = userId)
        coEvery { userManager.findById(userId) } returns user
        every { passwordFlowManager.signInEnabled } returns true
        coEvery { passwordManager.hasPassword(user) } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()
        every { session.purposes } returns
            listOf(InteractiveFlowPurpose.CONFIRM, InteractiveFlowPurpose.REAUTHENTICATION)

        val result = getSignInConfiguration()

        assertNull(result.linkProvider)
    }

    private suspend fun getSignInConfiguration(): SignInFlowResource {
        coEvery { clientMapper.toResourceOrNull(session) } returns null
        coEvery { stepUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<SignInFlowResource, SignInFlowResource>(
                    eq("encoded-state"), any(), any(), any(), any()
                )
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> SignInFlowResource?>(2)
            val mapResultToResource = arg<suspend (SignInFlowResource) -> SignInFlowResource>(4)
            mapResultToResource(run(session, flow)!!)
        }
        return controller.getSignInConfiguration(StateAuthentication("encoded-state"), observedRequestOf(), httpRequest)
    }
}
