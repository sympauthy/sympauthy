package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.ClientReferenceResourceMapper
import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.api.flow.resource.SignInFlowResource
import com.sympauthy.api.mapper.InteractiveFlowStepUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordManager
import com.sympauthy.business.flow.auth.manager.InteractiveAuthFlowSessionPasswordResetManager
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.manager.ProviderManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.config.model.EnabledUrlsConfig
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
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
    lateinit var sessionManager: InteractiveFlowSessionManager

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
            providerClaimsManager, engine, interactiveAuthFlowSessionManager, oauth2Manager, sessionManager,
            stepUriMapper, collectableClaimResourceMapper, clientMapper, interactiveAuthFlowSessionControllerUtil,
            uncheckedUrlsConfig
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val httpRequest = mockk<HttpRequest<*>> { every { locale } returns Optional.empty() }

    @Test
    fun `getSignInConfiguration - Publishes no password rule, since none holds at sign-in`() = runTest {
        every { session.userId } returns null
        coEvery { oauth2Manager.fetchOAuth2(session) } returns
            mockk<InteractiveFlowSessionOAuth2> { every { invitationId } returns null }
        every { passwordFlowManager.signInEnabled } returns true
        every { claimManager.listIdentifierClaims() } returns emptyList()
        every { collectableClaimResourceMapper.toResources(emptyList(), any()) } returns emptyList()
        coEvery { providerManager.listEnabledProviders() } returns emptyList()
        coEvery { interactiveAuthFlowSessionManager.isSignUpAllowed(session) } returns false
        every { passwordResetManager.isOffered(flow) } returns false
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

        val result = controller.getSignInConfiguration(
            StateAuthentication("encoded-state"), observedRequestOf(), httpRequest
        )

        assertNotNull(result.password, "signing in with a password is offered")
        assertNull(result.password?.passwordRules)
    }
}
