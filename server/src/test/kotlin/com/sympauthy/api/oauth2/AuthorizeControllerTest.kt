package com.sympauthy.api.oauth2

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.business.authorization.UncheckedAuthorizationRequest
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowStepResult
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager.StartedAuthorization
import com.sympauthy.business.oauth2.OAuth2ErrorCode.UNSUPPORTED_RESPONSE_TYPE
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RefusedCallException
import io.micronaut.http.HttpStatus
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration

@ExtendWith(MockKExtension::class)
class AuthorizeControllerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK(relaxed = true)
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @InjectMockKs
    lateinit var controller: AuthorizeController

    private val observed = observedRequestOf()

    @Test
    fun `authorize - Throws UNSUPPORTED_RESPONSE_TYPE when response_type is null`() = runTest {
        val exception = assertThrows<OAuth2Exception> {
            controller.authorize(
                observedRequest = observed,
                responseType = null,
                uncheckedClientId = "client",
                uncheckedRedirectUri = "https://example.com/callback",
                uncheckedScopes = null,
                uncheckedClientState = null,
                uncheckedClientNonce = null,
                uncheckedCodeChallenge = null,
                uncheckedCodeChallengeMethod = null,
                uncheckedInvitationToken = null,
                uncheckedMaxAge = null,
                uncheckedClaims = null
            )
        }
        assertEquals(UNSUPPORTED_RESPONSE_TYPE, exception.errorCode)
        assertEquals("authorize.response_type.missing", exception.detailsId)
    }

    @Test
    fun `authorize - Throws UNSUPPORTED_RESPONSE_TYPE when response_type is blank`() = runTest {
        val exception = assertThrows<OAuth2Exception> {
            controller.authorize(
                observedRequest = observed,
                responseType = "   ",
                uncheckedClientId = "client",
                uncheckedRedirectUri = "https://example.com/callback",
                uncheckedScopes = null,
                uncheckedClientState = null,
                uncheckedClientNonce = null,
                uncheckedCodeChallenge = null,
                uncheckedCodeChallengeMethod = null,
                uncheckedInvitationToken = null,
                uncheckedMaxAge = null,
                uncheckedClaims = null
            )
        }
        assertEquals(UNSUPPORTED_RESPONSE_TYPE, exception.errorCode)
        assertEquals("authorize.response_type.missing", exception.detailsId)
    }

    @Test
    fun `authorize - Throws UNSUPPORTED_RESPONSE_TYPE when response_type is token`() = runTest {
        val exception = assertThrows<OAuth2Exception> {
            controller.authorize(
                observedRequest = observed,
                responseType = "token",
                uncheckedClientId = "client",
                uncheckedRedirectUri = "https://example.com/callback",
                uncheckedScopes = null,
                uncheckedClientState = null,
                uncheckedClientNonce = null,
                uncheckedCodeChallenge = null,
                uncheckedCodeChallengeMethod = null,
                uncheckedInvitationToken = null,
                uncheckedMaxAge = null,
                uncheckedClaims = null
            )
        }
        assertEquals(UNSUPPORTED_RESPONSE_TYPE, exception.errorCode)
        assertEquals("authorize.response_type.invalid", exception.detailsId)
    }

    @Test
    fun `authorize - Throws UNSUPPORTED_RESPONSE_TYPE when response_type is unknown value`() = runTest {
        val exception = assertThrows<OAuth2Exception> {
            controller.authorize(
                observedRequest = observed,
                responseType = "id_token",
                uncheckedClientId = "client",
                uncheckedRedirectUri = "https://example.com/callback",
                uncheckedScopes = null,
                uncheckedClientState = null,
                uncheckedClientNonce = null,
                uncheckedCodeChallenge = null,
                uncheckedCodeChallengeMethod = null,
                uncheckedInvitationToken = null,
                uncheckedMaxAge = null,
                uncheckedClaims = null
            )
        }
        assertEquals(UNSUPPORTED_RESPONSE_TYPE, exception.errorCode)
        assertEquals("authorize.response_type.invalid", exception.detailsId)
    }

    @Test
    fun `authorize - Throws UNSUPPORTED_RESPONSE_TYPE when response_type has wrong casing`() = runTest {
        val exception = assertThrows<OAuth2Exception> {
            controller.authorize(
                observedRequest = observed,
                responseType = "Code",
                uncheckedClientId = "client",
                uncheckedRedirectUri = "https://example.com/callback",
                uncheckedScopes = null,
                uncheckedClientState = null,
                uncheckedClientNonce = null,
                uncheckedCodeChallenge = null,
                uncheckedCodeChallengeMethod = null,
                uncheckedInvitationToken = null,
                uncheckedMaxAge = null,
                uncheckedClaims = null
            )
        }
        assertEquals(UNSUPPORTED_RESPONSE_TYPE, exception.errorCode)
        assertEquals("authorize.response_type.invalid", exception.detailsId)
    }

    @Test
    fun `authorize - Returns 303 redirect to sign-in URI on valid code request`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val signInUri = URI("https://auth.example.com/sign-in?state=abc")

        coEvery {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "client",
                    redirectUri = "https://example.com/callback",
                    scopes = "openid profile",
                    state = "my-state",
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = null,
                    requestObject = null,
                    requestObjectUri = null
                )
            )
        } returns StartedAuthorization(session, flow, silent = false, opensOnSignUp = false)

        stubCurrentStep(session, flow, SIGN_IN_ANY_ACCOUNT, signInUri)

        val result = controller.authorize(
            observedRequest = observed,
            responseType = "code",
            uncheckedClientId = "client",
            uncheckedRedirectUri = "https://example.com/callback",
            uncheckedScopes = "openid profile",
            uncheckedClientState = "my-state",
            uncheckedClientNonce = null,
            uncheckedCodeChallenge = null,
            uncheckedCodeChallengeMethod = null,
            uncheckedInvitationToken = null,
            uncheckedMaxAge = null,
            uncheckedClaims = null
        )

        assertEquals(HttpStatus.SEE_OTHER, result.status)
        assertEquals(signInUri, result.header("Location")?.let { URI(it) })
        coVerify { interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observed) }
    }

    @Test
    fun `authorize - Sends the browser back to the client when the database's breaker cut the request`() = runTest {
        val refusal = RefusedCallException(Condition.Database, Duration.ofSeconds(10))
        val clientUri = URI("https://example.com/callback?error=temporarily_unavailable&state=my-state")
        coEvery { authorizationManager.startAuthorizationWith(any()) } throws IllegalStateException(refusal)
        coEvery { authorizationManager.recordTemporarilyUnavailable(any()) } just Runs
        coEvery { authorizationManager.getTemporarilyUnavailableRedirectUriOrNull(any()) } returns clientUri

        val result = authorizeValidCodeRequest()

        assertEquals(HttpStatus.SEE_OTHER, result.status)
        assertEquals(clientUri, result.header("Location")?.let { URI(it) })
        coVerify { authorizationManager.recordTemporarilyUnavailable(any()) }
        coVerify(exactly = 0) { interactiveAuthFlowSessionControllerUtil.observeStartedSession(any(), any()) }
    }

    @Test
    fun `authorize - Rethrows a cut that came once the session was written, to be answered 503`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val failure = IllegalStateException(RefusedCallException(Condition.Database, Duration.ofSeconds(10)))
        coEvery { authorizationManager.startAuthorizationWith(any()) } returns
            StartedAuthorization(session, mockk<InteractiveFlow>(), silent = false, opensOnSignUp = false)
        coEvery { engine.advance(session) } throws failure

        val thrown = assertThrows<IllegalStateException> { authorizeValidCodeRequest() }

        assertSame(failure, thrown)
        coVerify(exactly = 0) { authorizationManager.recordTemporarilyUnavailable(any()) }
    }

    @Test
    fun `authorize - Rethrows the cut to be answered 503 where it cannot be sent back to the client`() = runTest {
        val failure = IllegalStateException(RefusedCallException(Condition.Database, Duration.ofSeconds(10)))
        coEvery { authorizationManager.startAuthorizationWith(any()) } throws failure
        coEvery { authorizationManager.recordTemporarilyUnavailable(any()) } just Runs
        coEvery { authorizationManager.getTemporarilyUnavailableRedirectUriOrNull(any()) } returns null

        val thrown = assertThrows<IllegalStateException> { authorizeValidCodeRequest() }

        assertSame(failure, thrown)
    }

    @Test
    fun `authorize - Sends a refused request forbidding any page to its redirect_uri`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val clientUri = URI("https://example.com/callback?error=login_required&state=my-state")
        coEvery { authorizationManager.startAuthorizationWith(any()) } returns
            StartedAuthorization(session, mockk<InteractiveFlow>(), silent = true, opensOnSignUp = false)
        coEvery { engine.advance(session) } returns InteractiveFlowStepResult(session, InteractiveFlowStepPage.Error)
        coEvery { pageUriMapper.getLeaveUriOrNull(session) } returns clientUri

        val result = authorizeValidCodeRequest()

        assertEquals(HttpStatus.SEE_OTHER, result.status)
        assertEquals(clientUri, result.header("Location")?.let { URI(it) })
        coVerify { interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observed) }
    }

    @Test
    fun `authorize - Sends a refused request forbidding any page to the error page where it cannot reach the client`() =
        runTest {
            val session = mockk<InteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val errorUri = URI("https://auth.example.com/error?state=abc")
            coEvery { authorizationManager.startAuthorizationWith(any()) } returns
                StartedAuthorization(session, flow, silent = true, opensOnSignUp = false)
            stubCurrentStep(session, flow, InteractiveFlowStepPage.Error, errorUri)
            coEvery { pageUriMapper.getLeaveUriOrNull(session) } returns null

            val result = authorizeValidCodeRequest()

            assertEquals(errorUri, result.header("Location")?.let { URI(it) })
        }

    @Test
    fun `authorize - Sends a refused request allowing pages to the error page`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val errorUri = URI("https://auth.example.com/error?state=abc")
        coEvery { authorizationManager.startAuthorizationWith(any()) } returns
            StartedAuthorization(session, flow, silent = false, opensOnSignUp = false)
        stubCurrentStep(session, flow, InteractiveFlowStepPage.Error, errorUri)

        val result = authorizeValidCodeRequest()

        assertEquals(errorUri, result.header("Location")?.let { URI(it) })
        coVerify(exactly = 0) { pageUriMapper.getLeaveUriOrNull(any()) }
    }

    @Test
    fun `authorize - Sends a request opening on the sign-up page there rather than to the sign-in page`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val signUpUri = URI("https://auth.example.com/sign-up?state=abc")
        coEvery { authorizationManager.startAuthorizationWith(any()) } returns
            StartedAuthorization(session, flow, silent = false, opensOnSignUp = true)
        coEvery { engine.advance(session) } returns InteractiveFlowStepResult(session, SIGN_IN_ANY_ACCOUNT)
        coEvery { pageUriMapper.toRedirectUri(session, flow, InteractiveFlowStepPage.SignUp) } returns signUpUri

        val result = authorizeValidCodeRequest()

        assertEquals(signUpUri, result.header("Location")?.let { URI(it) })
    }

    @Test
    fun `authorize - Sends a request opening on the sign-up page to the page it stands on where that is no sign-in`() =
        runTest {
            val session = mockk<InteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val errorUri = URI("https://auth.example.com/error?state=abc")
            coEvery { authorizationManager.startAuthorizationWith(any()) } returns
                StartedAuthorization(session, flow, silent = false, opensOnSignUp = true)
            stubCurrentStep(session, flow, InteractiveFlowStepPage.Error, errorUri)

            val result = authorizeValidCodeRequest()

            assertEquals(errorUri, result.header("Location")?.let { URI(it) })
        }

    private suspend fun authorizeValidCodeRequest() = controller.authorize(
        observedRequest = observed,
        responseType = "code",
        uncheckedClientId = "client",
        uncheckedRedirectUri = "https://example.com/callback",
        uncheckedScopes = "openid profile",
        uncheckedClientState = "my-state",
        uncheckedClientNonce = null,
        uncheckedCodeChallenge = null,
        uncheckedCodeChallengeMethod = null,
        uncheckedInvitationToken = null,
        uncheckedMaxAge = null,
        uncheckedClaims = null
    )

    @Test
    fun `authorize - Passes all query parameters to startAuthorizationWith`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val signInUri = URI("https://auth.example.com/sign-in?state=abc")

        coEvery {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "my-client",
                    redirectUri = "https://example.com/cb",
                    scopes = "openid email",
                    state = "my-state",
                    nonce = "my-nonce",
                    codeChallenge = "challenge123",
                    codeChallengeMethod = "S256",
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = "login",
                    requestObject = null,
                    requestObjectUri = null
                )
            )
        } returns StartedAuthorization(session, flow, silent = false, opensOnSignUp = false)

        stubCurrentStep(session, flow, SIGN_IN_ANY_ACCOUNT, signInUri)

        controller.authorize(
            observedRequest = observed,
            responseType = "code",
            uncheckedClientId = "my-client",
            uncheckedRedirectUri = "https://example.com/cb",
            uncheckedScopes = "openid email",
            uncheckedClientState = "my-state",
            uncheckedClientNonce = "my-nonce",
            uncheckedCodeChallenge = "challenge123",
            uncheckedCodeChallengeMethod = "S256",
            uncheckedInvitationToken = null,
            uncheckedMaxAge = null,
            uncheckedClaims = null,
            uncheckedPrompt = "login"
        )

        coVerify(exactly = 1) {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "my-client",
                    redirectUri = "https://example.com/cb",
                    scopes = "openid email",
                    state = "my-state",
                    nonce = "my-nonce",
                    codeChallenge = "challenge123",
                    codeChallengeMethod = "S256",
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = "login",
                    requestObject = null,
                    requestObjectUri = null
                )
            )
        }
    }

    @Test
    fun `authorize - Passes the request object parameters to startAuthorizationWith`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val signInUri = URI("https://auth.example.com/sign-in?state=abc")

        coEvery {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "my-client",
                    redirectUri = null,
                    scopes = null,
                    state = null,
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = null,
                    requestObject = "eyJhbGciOiJub25lIn0.e30.",
                    requestObjectUri = "https://client.example.com/request.jwt"
                )
            )
        } returns StartedAuthorization(session, flow, silent = false, opensOnSignUp = false)

        stubCurrentStep(session, flow, SIGN_IN_ANY_ACCOUNT, signInUri)

        controller.authorize(
            observedRequest = observed,
            responseType = "code",
            uncheckedClientId = "my-client",
            uncheckedRedirectUri = null,
            uncheckedScopes = null,
            uncheckedClientState = null,
            uncheckedClientNonce = null,
            uncheckedCodeChallenge = null,
            uncheckedCodeChallengeMethod = null,
            uncheckedInvitationToken = null,
            uncheckedMaxAge = null,
            uncheckedClaims = null,
            uncheckedRequest = "eyJhbGciOiJub25lIn0.e30.",
            uncheckedRequestUri = "https://client.example.com/request.jwt"
        )

        coVerify(exactly = 1) {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "my-client",
                    redirectUri = null,
                    scopes = null,
                    state = null,
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = null,
                    requestObject = "eyJhbGciOiJub25lIn0.e30.",
                    requestObjectUri = "https://client.example.com/request.jwt"
                )
            )
        }
    }

    @Test
    fun `authorize - Passes null for absent optional parameters`() = runTest {
        val session = mockk<InteractiveFlowSession>()
        val flow = mockk<InteractiveFlow>()
        val signInUri = URI("https://auth.example.com/sign-in?state=abc")

        coEvery {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "client",
                    redirectUri = null,
                    scopes = null,
                    state = null,
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = null,
                    requestObject = null,
                    requestObjectUri = null
                )
            )
        } returns StartedAuthorization(session, flow, silent = false, opensOnSignUp = false)

        stubCurrentStep(session, flow, SIGN_IN_ANY_ACCOUNT, signInUri)

        controller.authorize(
            observedRequest = observed,
            responseType = "code",
            uncheckedClientId = "client",
            uncheckedRedirectUri = null,
            uncheckedScopes = null,
            uncheckedClientState = null,
            uncheckedClientNonce = null,
            uncheckedCodeChallenge = null,
            uncheckedCodeChallengeMethod = null,
            uncheckedInvitationToken = null,
            uncheckedMaxAge = null,
            uncheckedClaims = null
        )

        coVerify(exactly = 1) {
            authorizationManager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "client",
                    redirectUri = null,
                    scopes = null,
                    state = null,
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = null,
                    prompt = null,
                    requestObject = null,
                    requestObjectUri = null
                )
            )
        }
    }

    private fun stubCurrentStep(
        session: InteractiveFlowSession,
        flow: InteractiveFlow,
        step: InteractiveFlowStepPage,
        redirectUri: URI
    ) {
        coEvery { engine.advance(session) } returns InteractiveFlowStepResult(session, step)
        coEvery { pageUriMapper.toRedirectUri(session, flow, step) } returns redirectUri
    }
}
