package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.flow.step.signin.manager.InteractiveAuthFlowSessionProviderEstablisher
import com.sympauthy.business.flow.step.signin.manager.ProviderUserEstablishment
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.business.provider.model.RawProviderClaims
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.model.User
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.SIGN_IN
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics.Companion.SIGN_UP
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.extension.ExtendWith
import java.util.UUID

@ExtendWith(MockKExtension::class)
class OAuth2AuthorizeCredentialApplierTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var establisher: InteractiveAuthFlowSessionProviderEstablisher

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var applier: OAuth2AuthorizeCredentialApplier

    private val sessionId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
    private val observedRequest = observedRequestOf()
    private val provider = mockk<EnabledProvider> { every { id } returns "provider" }
    private val claims = RawProviderClaims(subject = "subject")

    /** The kinds applying a credential declared, in order; none declared leaves the sign-in it was opened as. */
    private val declaredKinds = mutableListOf<String?>()
    private val declareKind: (String?) -> Unit = { declaredKinds += it }

    /** The session as it stands once an account is set on it, answering for an id of its own. */
    private fun signedInSession() = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }

    @Test
    fun `checkProviderMayAuthorize - Lets any provider establish an account`() = runTest {
        assertDoesNotThrow { applier.checkProviderMayAuthorize(session, "provider") }
    }

    @Test
    fun `apply - Signs the account a password matched in, stamping the place before the authentication date`() =
        runTest {
            val userId = UUID.randomUUID()
            val password = VerifiedCredential.Password(
                user = mockk<User> { every { id } returns userId },
                passwordId = UUID.randomUUID()
            )
            val signedIn = signedInSession()
            coJustRun { userSecurityContextManager.markProven(sessionId, observedRequest) }
            coEvery { sessionManager.setAuthenticatedUserId(session, userId, any()) } returns signedIn
            coJustRun { oauth2Manager.setAuthenticationDate(signedIn, password.passwordId) }

            val result = applier.apply(session, password, observedRequest, declareKind)

            assertSame(signedIn, result)
            assertTrue(declaredKinds.isEmpty())
            coVerifyOrder {
                userSecurityContextManager.markProven(sessionId, observedRequest)
                sessionManager.setAuthenticatedUserId(session, userId, any())
                oauth2Manager.setAuthenticationDate(signedIn, password.passwordId)
            }
        }

    @Test
    fun `apply - Signs in the account a provider identity is linked to, refreshing its claims`() = runTest {
        val userId = UUID.randomUUID()
        val linkedUserInfo = mockk<ProviderUserInfo> { every { this@mockk.userId } returns userId }
        val identity = VerifiedCredential.ProviderIdentity(provider, claims, linkedUserInfo)
        val signedIn = signedInSession()
        coJustRun { providerClaimsManager.refreshUserInfo(linkedUserInfo, claims) }
        coEvery { sessionManager.setAuthenticatedUserId(session, userId, signedUp = false) } returns signedIn
        coJustRun { userSecurityContextManager.markProven(sessionId, observedRequest) }
        coJustRun { oauth2Manager.setAuthenticationDate(signedIn, passwordId = null) }

        val result = applier.apply(session, identity, observedRequest, declareKind)

        assertSame(signedIn, result)
        assertTrue(declaredKinds.isEmpty())
        coVerify { providerClaimsManager.refreshUserInfo(linkedUserInfo, claims) }
        coVerify { userSecurityContextManager.markProven(sessionId, observedRequest) }
        coVerify { oauth2Manager.setAuthenticationDate(signedIn, passwordId = null) }
        coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
    }

    @Test
    fun `apply - Signs up an account for a provider identity linked to none, declaring a sign-up`() = runTest {
        val createdId = UUID.randomUUID()
        val identity = VerifiedCredential.ProviderIdentity(provider, claims, linkedUserInfo = null)
        val signedIn = signedInSession()
        coEvery { establisher.establishNewProviderUser(session, provider, claims) } returns
            ProviderUserEstablishment.Established(userId = createdId)
        coEvery { sessionManager.setAuthenticatedUserId(session, createdId, signedUp = true) } returns signedIn
        coJustRun { userSecurityContextManager.markProven(sessionId, observedRequest) }
        coJustRun { oauth2Manager.setAuthenticationDate(signedIn, passwordId = null) }

        val result = applier.apply(session, identity, observedRequest, declareKind)

        assertSame(signedIn, result)
        assertEquals(listOf<String?>(SIGN_UP), declaredKinds)
        coVerify { userSecurityContextManager.markProven(sessionId, observedRequest) }
        coVerify { oauth2Manager.setAuthenticationDate(signedIn, passwordId = null) }
    }

    @Test
    fun `apply - Signs nobody in where a provider identity collides with an existing account, declaring a sign-in`() =
        runTest {
            val identity = VerifiedCredential.ProviderIdentity(provider, claims, linkedUserInfo = null)
            val gated = mockk<OnGoingInteractiveFlowSession>()
            coEvery { establisher.establishNewProviderUser(session, provider, claims) } returns
                ProviderUserEstablishment.Gated(gated)

            val result = applier.apply(session, identity, observedRequest, declareKind)

            assertSame(gated, result)
            assertEquals(listOf<String?>(SIGN_UP, SIGN_IN), declaredKinds)
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
            coVerify(exactly = 0) { oauth2Manager.setAuthenticationDate(any(), any()) }
        }
}
