package com.sympauthy.business.flow.provider

import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialDispatcher
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowHandlerRegistry
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.step.linkprovider.InteractiveFlowSessionStepLinkProvider
import com.sympauthy.business.flow.step.linkprovider.LinkProviderCredentialApplier
import com.sympauthy.business.flow.step.linkprovider.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.flow.step.reauthentication.InteractiveFlowSessionStepReauthentication
import com.sympauthy.business.flow.step.reauthentication.ReauthenticationCredentialApplier
import com.sympauthy.business.flow.step.reauthentication.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.flow.step.signin.AccountEstablishingCredentialApplier
import com.sympauthy.business.flow.step.signin.InteractiveAuthFlowSessionProviderEstablisher
import com.sympauthy.business.flow.step.signin.ProviderUserEstablishment
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderAuthentication
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderClaimsResolver
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.provider.ProviderOpenIdConnectAuthorizationRedirect
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.provider.config.ProviderOAuth2Config
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.business.provider.config.ProviderUserInfoConfig
import com.sympauthy.business.provider.oauth2.ProviderOAuth2Tokens
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.TakenIdentifier
import com.sympauthy.business.user.UserManager
import com.sympauthy.client.oauth2.TokenEndpointClient
import com.sympauthy.client.oauth2.TokenEndpointResponse
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.AuthenticationMetrics.Companion.AUTHENTICATION_ATTEMPTS
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.InMemoryMetrics
import com.sympauthy.platform.telemetry.LockMetrics
import com.sympauthy.platform.telemetry.Outcome
import com.sympauthy.platform.telemetry.attributes
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.http.client.exceptions.ReadTimeoutException
import io.mockk.*
import io.mockk.coJustRun
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionOAuth2ProviderManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var providerManager: InteractiveFlowSessionProviderManager

    @MockK
    lateinit var reauthenticationManager: ReauthenticationInteractiveFlowStepManager

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @MockK
    lateinit var providerConfigManager: ProviderManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var providerClaimsResolver: ProviderClaimsResolver

    @MockK
    lateinit var tokenEndpointClient: TokenEndpointClient

    @MockK
    lateinit var establisher: InteractiveAuthFlowSessionProviderEstablisher

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowStepManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /**
     * The real manager over the stripe table, so a test can say which rows a link had to hold: it reads the
     * subject and the owner of the identifier values again inside the block, and a double answering for
     * `withLock` would run that block whether or not anything was ever locked.
     */
    @SpyK
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @MockK
    lateinit var remoteCallMonitor: RemoteCallMonitor

    @MockK(relaxed = true)
    lateinit var signInRecorder: InteractiveFlowSignInRecorder

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    private val metrics = InMemoryMetrics()

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(metrics.openTelemetry)

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    lateinit var manager: InteractiveFlowSessionOAuth2ProviderManager

    /**
     * The manager over the real dispatch and the components applying a credential, built on the doubles above, so
     * a callback is asserted by what it does to the session whichever step applies it.
     */
    @BeforeEach
    fun createManager() {
        val credentialDispatcher = InteractiveFlowCredentialDispatcher(
            handlerRegistry = InteractiveFlowHandlerRegistry(
                handlers = emptyList(),
                credentialAppliers = listOf(
                    ReauthenticationCredentialApplier(reauthenticationManager, providerClaimsManager, signInRecorder),
                    AccountEstablishingCredentialApplier(
                        sessionManager = sessionManager,
                        authorizationManager = authorizationManager,
                        userSecurityContextManager = userSecurityContextManager,
                        providerClaimsManager = providerClaimsManager,
                        establisher = establisher,
                        customSpanTracer = customSpanTracer
                    ),
                    LinkProviderCredentialApplier(
                        linkProviderManager = linkProviderManager,
                        providerClaimsManager = providerClaimsManager,
                        userManager = userManager,
                        claimManager = claimManager,
                        collectedClaimManager = collectedClaimManager,
                        lockManager = lockManager,
                        uncheckedAuthConfig = uncheckedAuthConfig,
                        auditManager = auditManager
                    )
                ),
                flowTypeHandlers = emptyList()
            ),
            providerClaimsManager = providerClaimsManager
        )
        manager = spyk(
            InteractiveFlowSessionOAuth2ProviderManager(
                sessionManager = sessionManager,
                providerManager = providerManager,
                providerConfigManager = providerConfigManager,
                providerClaimsManager = providerClaimsManager,
                providerClaimsResolver = providerClaimsResolver,
                credentialDispatcher = credentialDispatcher,
                authorizationManager = authorizationManager,
                tokenEndpointClient = tokenEndpointClient,
                remoteCallMonitor = remoteCallMonitor,
                authenticationMetrics = authenticationMetrics
            )
        )
    }

    private val redirectUri = URI.create("https://auth.example.com/api/v1/flow/providers/test-provider/callback")

    /** The verifier of RFC 7636 Appendix B, whose S256 challenge is [codeChallenge]. */
    private val codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

    private val codeChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"

    private val email = "user@example.com"

    private val foldedEmail = "user@example.com"
    /** The account a refusal names as holding the value, which reaches an operator and never the person refused. */
    private val ownerId = UUID.randomUUID()


    /**
     * Where a session stands while [step] drives it, with a page that step presents: only the step is
     * what picks which applies a credential.
     */
    private fun currentOf(step: InteractiveFlowStep) = InteractiveFlowCurrentStep(
        step,
        when (step) {
            InteractiveFlowStep.CONFIRM -> InteractiveFlowStepPage.Confirm
            InteractiveFlowStep.SIGN_IN -> SIGN_IN_ANY_ACCOUNT
            InteractiveFlowStep.SIGN_UP -> InteractiveFlowStepPage.SignUp
            InteractiveFlowStep.CONSENT -> InteractiveFlowStepPage.Consent(scopes = listOf("profile"))
            InteractiveFlowStep.CLAIMS -> InteractiveFlowStepPage.CollectClaims
            InteractiveFlowStep.CLAIMS_VALIDATION -> InteractiveFlowStepPage.ValidateClaims(media = null)
            InteractiveFlowStep.MFA_ENROLLMENT -> InteractiveFlowStepPage.MfaSelectionForEnrollment
            InteractiveFlowStep.TOTP_ENROLLMENT -> InteractiveFlowStepPage.MfaTotpEnroll
            InteractiveFlowStep.PASSKEY_ENROLLMENT -> InteractiveFlowStepPage.MfaPasskeyEnroll
            InteractiveFlowStep.PASSKEY_CHALLENGE -> InteractiveFlowStepPage.MfaPasskeyChallenge
            InteractiveFlowStep.MFA_CHALLENGE -> InteractiveFlowStepPage.MfaSelectionForChallenge
            InteractiveFlowStep.TOTP_CHALLENGE -> InteractiveFlowStepPage.MfaTotpChallenge
            InteractiveFlowStep.REAUTHENTICATION ->
                InteractiveFlowStepPage.SignIn(userId = null, signUpAllowed = false, passwordResetAllowed = false)
            InteractiveFlowStep.LINK_PROVIDER -> InteractiveFlowStepPage.AuthorizeProvider("test-provider")
            InteractiveFlowStep.PASSWORD_RESET -> InteractiveFlowStepPage.ResetPassword
            InteractiveFlowStep.PASSWORD_RESET_VALIDATION -> InteractiveFlowStepPage.ResetPasswordValidate
            InteractiveFlowStep.PASSWORD_RESET_CHOICE -> InteractiveFlowStepPage.ResetPasswordChoose
        },
        mockk()
    )

    /** The link [session] makes names its provider and no subject, as one a client started does. */
    private fun linkingAnyIdentity(session: OnGoingInteractiveFlowSession) {
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns null
    }

    /**
     * Put a re-authentication gate naming [accountId] in front of [session], and return its record.
     */
    private fun reauthenticating(
        session: OnGoingInteractiveFlowSession,
        accountId: UUID
    ): InteractiveFlowSessionStepReauthentication {
        val reauthentication = InteractiveFlowSessionStepReauthentication(
            sessionId = UUID.randomUUID(),
            userId = accountId
        )
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns reauthentication
        return reauthentication
    }

    /** The refusal [ProviderClaimsManager.checkLinkedTo] answers for [provider], which its own test holds. */
    private fun notLinked(provider: EnabledProvider) = recoverableBusinessExceptionOf(
        detailsId = "provider.not_linked",
        descriptionId = "description.provider.not_linked",
        "providerId" to provider.id
    )

    private fun createProvider(): EnabledProvider {
        return EnabledProvider(
            id = "test-provider",
            name = "Test Provider",
            userInfo = mockk<ProviderUserInfoConfig>(),
            auth = mockk<ProviderOAuth2Config>()
        )
    }

    @Test
    fun `getOAuth2 - Return config when provider uses OAuth2`() {
        val oauth2Config = mockk<ProviderOAuth2Config>()
        val provider = EnabledProvider(
            id = "test-provider",
            name = "Test Provider",
            userInfo = mockk<ProviderUserInfoConfig>(),
            auth = oauth2Config
        )

        val result = manager.getOAuth2(provider)

        assertSame(oauth2Config, result)
    }

    /** What the monitor's judge was handed, which is what the provider's condition and the metric count. */
    private val judgedFailures = mutableListOf<Throwable>()

    private fun stubTokenEndpointFailing(failure: Exception) {
        coEvery {
            remoteCallMonitor.observe<TokenEndpointResponse>(any(), any(), any(), any(), any())
        } coAnswers {
            try {
                arg<suspend () -> TokenEndpointResponse>(4).invoke()
            } catch (e: Exception) {
                arg<(Throwable) -> Outcome>(2).invoke(e)
                judgedFailures += e
                throw e
            }
        }
        coEvery { tokenEndpointClient.fetchTokens(any()) } throws failure
    }

    private fun answered(status: Int, body: Map<String, String>? = null) = HttpClientResponseException(
        "Answered $status",
        HttpResponse.status<Any>(status, "Answered").apply { if (body != null) body(body) }
    )

    private suspend fun fetchTokensFailure(): BusinessException {
        val auth = ProviderOAuth2Config(
            clientId = "client-id",
            clientSecret = "client-secret",
            scopes = null,
            authorizationUri = URI.create("https://provider.example.com/authorize"),
            tokenUri = URI.create("https://provider.example.com/token")
        )
        return assertThrows<BusinessException> {
            manager.fetchTokens(createProvider(), auth, "code", redirectUri, codeVerifier)
        }
    }

    @Test
    fun `fetchTokens - Refuse the code the provider answers invalid_grant for, failing the session`() = runTest {
        stubTokenEndpointFailing(answered(400, mapOf("error" to "invalid_grant")))

        val failure = fetchTokensFailure()

        assertEquals("provider.token.code_refused", failure.detailsId)
        assertFalse(failure.recoverable)
        assertEquals(HttpStatus.BAD_REQUEST, failure.recommendedStatus)
        assertEquals("test-provider", failure.values["providerId"])
    }

    @Test
    fun `fetchTokens - Name the error the provider refused this server's request with`() = runTest {
        stubTokenEndpointFailing(answered(401, mapOf("error" to "invalid_client")))

        val failure = fetchTokensFailure()

        assertEquals("provider.token.request_refused", failure.detailsId)
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
        assertEquals("invalid_client", failure.values["error"])
    }

    @Test
    fun `fetchTokens - Fail the session where the provider answers a 4xx that names no error`() = runTest {
        stubTokenEndpointFailing(answered(429))

        val failure = fetchTokensFailure()

        assertEquals("provider.token.failed", failure.detailsId)
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
    }

    @Test
    fun `fetchTokens - Fail the session where the provider answers with a 5xx, even one naming an error`() =
        runTest {
            stubTokenEndpointFailing(answered(502, mapOf("error" to "invalid_grant")))

            val failure = fetchTokensFailure()

            assertEquals("provider.token.failed", failure.detailsId)
        }

    @Test
    fun `fetchTokens - Fail the session where the provider answers with a status HttpStatus does not name`() =
        runTest {
            stubTokenEndpointFailing(answered(520))

            val failure = fetchTokensFailure()

            assertEquals("provider.token.failed", failure.detailsId)
        }

    @Test
    fun `fetchTokens - Fail the session where the provider does not answer in time`() = runTest {
        stubTokenEndpointFailing(ReadTimeoutException.TIMEOUT_EXCEPTION)

        val failure = fetchTokensFailure()

        assertEquals("provider.token.failed", failure.detailsId)
        assertFalse(failure.recoverable)
    }

    @Test
    fun `fetchTokens - Have the provider's failure judged as it was thrown, not as the flow reports it`() = runTest {
        val thrown = answered(503)
        stubTokenEndpointFailing(thrown)

        val failure = fetchTokensFailure()

        assertSame(thrown, judgedFailures.single())
        assertSame(thrown, failure.cause)
    }

    @Test
    fun `authorizeWithProvider - Reject on a re-authentication a provider not linked to the session user`() = runTest {
        val userId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
        val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)
        coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
            InteractiveFlowSessionStepReauthentication(sessionId = UUID.randomUUID(), userId = userId)
        coEvery { providerClaimsManager.checkLinkedTo(userId, provider.id) } throws notLinked(provider)

        val exception = assertThrows<BusinessException> {
            manager.authorizeWithProvider(session, current, provider.id, redirectUri)
        }

        assertEquals("provider.not_linked", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { providerManager.setProvider(any(), any(), any()) }
    }

    /**
     * Stub the provider callback chain (token exchange, claim resolution, stored-subject lookup) up to the
     * point where the re-authentication branch is evaluated. fetchTokens is final, stubbed on the spy manager.
     *
     * [committedSince] is what a second read of the subject answers: the link path reads it again under its
     * lock, and another writer may have committed one in between. [assertedEmail] is null for a provider
     * that omits the claim.
     *
     * The session serves an authorization asking the person's authentication to be no older than [maxAge], the
     * person was sent to the provider at [sentAt], and the provider states they authenticated at
     * [authenticationDate]. Where [refused], the callback is refused before the subject is looked up.
     */
    private fun stubProviderCallbackChain(
        session: OnGoingInteractiveFlowSession,
        provider: EnabledProvider,
        subject: String,
        existingUserInfo: ProviderUserInfo?,
        committedSince: ProviderUserInfo? = existingUserInfo,
        assertedEmail: String? = email,
        maxAge: Duration? = null,
        authenticationDate: LocalDateTime? = null,
        sentAt: LocalDateTime = LocalDateTime.now(),
        refused: Boolean = false
    ): RawProviderClaims {
        val sessionProvider = mockk<InteractiveFlowSessionProvider> {
            every { providerId } returns provider.id
            every { providerCodeVerifier } returns codeVerifier
            if (maxAge != null) every { redirectDate } returns sentAt
        }
        val tokens = mockk<ProviderOAuth2Tokens>()
        val rawUserInfo = RawProviderClaims(subject = subject, email = assertedEmail)
        coEvery { providerManager.fetchProviderOrNull(session) } returns sessionProvider
        every { providerConfigManager.isDeclared(provider.id) } returns true
        coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
        coEvery { manager.fetchTokens(provider, provider.auth, "code", redirectUri, codeVerifier) } returns tokens
        coEvery { providerManager.buildProviderNonceOrNull(sessionProvider) } returns null
        coEvery { providerClaimsResolver.resolveAuthentication(provider, tokens, null) } returns
            ProviderAuthentication(rawUserInfo, authenticationDate)
        servingAuthorization(session, maxAge = maxAge)
        if (!refused) {
            coEvery { providerClaimsManager.findByProviderAndSubject(provider, subject) } returnsMany
                listOf(existingUserInfo, committedSince)
        }
        return rawUserInfo
    }

    /**
     * Have [session] serve an authorization carrying [maxAge], `prompt=login` where [loginPrompted] and
     * `prompt=select_account` where [selectAccountPrompted].
     */
    private fun servingAuthorization(
        session: OnGoingInteractiveFlowSession,
        maxAge: Duration? = null,
        loginPrompted: Boolean = false,
        selectAccountPrompted: Boolean = false
    ) {
        coEvery {
            authorizationManager.fetchServedOAuth2OrNull(session)
        } returns InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = "client",
            redirectUri = "https://client.example.com/callback",
            requestedScopes = emptyList(),
            maxAge = maxAge,
            loginPrompted = loginPrompted,
            selectAccountPrompted = selectAccountPrompted
        )
    }

    private fun createOpenIdConnectProvider() = EnabledProvider(
        id = "test-provider",
        name = "Test Provider",
        userInfo = null,
        auth = ProviderOpenIdConnectConfig(
            clientId = "client-id",
            clientSecret = "client-secret",
            scopes = listOf("openid"),
            issuer = URI.create("https://provider.example.com"),
            authorizationUri = URI.create("https://provider.example.com/authorize"),
            tokenUri = URI.create("https://provider.example.com/token"),
            jwksUri = URI.create("https://provider.example.com/jwks")
        )
    )

    /** A session signing in any account, standing on its sign-in step. */
    private fun signingIn() = mockk<OnGoingInteractiveFlowSession> {
        every { userId } returns null
        every { steps } returns listOf(InteractiveFlowStep.SIGN_IN)
    }

    /** The query of the URI the manager sends [session], signing in, to [provider] with, decoded. */
    private suspend fun authorizeQuery(
        session: OnGoingInteractiveFlowSession,
        provider: EnabledProvider
    ): Map<String, String> {
        coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
        coEvery { sessionManager.encodeState(session) } returns "state"
        val sent = InteractiveFlowSessionProvider(
            sessionId = UUID.randomUUID(),
            providerId = provider.id,
            providerCodeVerifier = codeVerifier,
            redirectDate = LocalDateTime.now()
        )
        if (provider.auth is ProviderOpenIdConnectConfig) {
            coEvery { providerManager.setProvider(session, provider.id, generateNonce = true) } returns sent
            coEvery { providerManager.buildProviderNonceOrNull(sent) } returns "nonce"
        } else {
            coEvery { providerManager.setProvider(session, provider.id) } returns sent
        }
        val uri = manager.authorizeWithProvider(
            session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri
        )
        return uri.rawQuery.split('&').associate {
            val (key, value) = it.split('=', limit = 2)
            key to java.net.URLDecoder.decode(value, Charsets.UTF_8)
        }
    }

    @Test
    fun `authorizeWithProvider - Ask an OpenID Connect provider for the authentication the authorization asks for`() =
        runTest {
            val session = signingIn()
            servingAuthorization(
                session,
                maxAge = Duration.ofMinutes(5),
                loginPrompted = true,
                selectAccountPrompted = true
            )

            val query = authorizeQuery(session, createOpenIdConnectProvider())

            assertEquals("0", query["max_age"])
            assertEquals(ProviderOpenIdConnectAuthorizationRedirect.AUTH_TIME_CLAIMS_REQUEST, query["claims"])
            assertEquals("select_account", query["prompt"])
        }

    @Test
    fun `authorizeWithProvider - Pass on the max_age of an authorization asking no login`() = runTest {
        val session = signingIn()
        servingAuthorization(session, maxAge = Duration.ofMinutes(5))

        val query = authorizeQuery(session, createOpenIdConnectProvider())

        assertEquals("300", query["max_age"])
        assertEquals(ProviderOpenIdConnectAuthorizationRedirect.AUTH_TIME_CLAIMS_REQUEST, query["claims"])
        assertNull(query["prompt"])
    }

    @Test
    fun `authorizeWithProvider - Ask an OpenID Connect provider nothing where the authorization asks nothing`() =
        runTest {
            val session = signingIn()
            servingAuthorization(session)

            val query = authorizeQuery(session, createOpenIdConnectProvider())

            assertNull(query["max_age"])
            assertNull(query["claims"])
            assertNull(query["prompt"])
        }

    @Test
    fun `authorizeWithProvider - Send an OpenID Connect provider the challenge of the verifier the session keeps`() =
        runTest {
            val session = signingIn()
            servingAuthorization(session)

            val query = authorizeQuery(session, createOpenIdConnectProvider())

            assertEquals(codeChallenge, query["code_challenge"])
            assertEquals("S256", query["code_challenge_method"])
            assertEquals("nonce", query["nonce"])
        }

    @Test
    fun `authorizeWithProvider - Send an OAuth 2 provider the challenge of the verifier the session keeps`() =
        runTest {
            val session = signingIn()
            servingAuthorization(session)
            val provider = EnabledProvider(
                id = "test-provider",
                name = "Test Provider",
                userInfo = mockk<ProviderUserInfoConfig>(),
                auth = ProviderOAuth2Config(
                    clientId = "client-id",
                    clientSecret = "client-secret",
                    scopes = null,
                    authorizationUri = URI.create("https://provider.example.com/authorize"),
                    tokenUri = URI.create("https://provider.example.com/token")
                )
            )

            val query = authorizeQuery(session, provider)

            assertEquals(codeChallenge, query["code_challenge"])
            assertEquals("S256", query["code_challenge_method"])
            assertNull(query["nonce"])
        }

    @Test
    fun `authorizeWithProvider - Ask nothing of a provider for a session serving no authorization`() = runTest {
        val session = signingIn()
        coEvery { authorizationManager.fetchServedOAuth2OrNull(session) } returns null

        val query = authorizeQuery(session, createOpenIdConnectProvider())

        assertNull(query["max_age"])
        assertNull(query["prompt"])
    }

    @Test
    @Suppress("MaxLineLength")
    fun `authorizeWithProvider - Refuse an OAuth 2 provider where the authorization asks for a recent authentication`() =
        runTest {
            val provider = createProvider()
            val session = signingIn()
            servingAuthorization(session, loginPrompted = true)
            coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
            coEvery { sessionManager.encodeState(session) } returns "state"

            val exception = assertThrows<BusinessException> {
                manager.authorizeWithProvider(session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri)
            }

            assertEquals("provider.recent_authentication_unsupported", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { providerManager.setProvider(any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse a callback on a session never sent to a provider, redeeming nothing`() =
        runTest {
            val provider = createOpenIdConnectProvider()
            val session = signingIn()
            coEvery { providerManager.fetchProviderOrNull(session) } returns null
            every { providerConfigManager.isDeclared(provider.id) } returns true

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri,
                    authorizeCode = "code", observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.web_oauth2_provider.not_started", exception.detailsId)
            assertFalse(exception.recoverable)
            coVerify(exactly = 0) { manager.fetchTokens(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse an error reported on a session never sent to a provider`() = runTest {
        val session = signingIn()
        coEvery { providerManager.fetchProviderOrNull(session) } returns null
        every { providerConfigManager.isDeclared("test-provider") } returns true

        val exception = assertThrows<BusinessException> {
            manager.signInOrSignUpUsingProvider(
                session, currentOf(InteractiveFlowStep.SIGN_IN), "test-provider", redirectUri,
                authorizeCode = null, observedRequest = observedRequestOf(), providerError = "access_denied"
            )
        }

        assertEquals("flow.web_oauth2_provider.not_started", exception.detailsId)
    }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse an OpenID Connect callback on a record holding no nonce`() = runTest {
        val provider = createOpenIdConnectProvider()
        val session = signingIn()
        val sessionProvider = InteractiveFlowSessionProvider(
            sessionId = UUID.randomUUID(),
            providerId = provider.id,
            providerCodeVerifier = codeVerifier,
            redirectDate = LocalDateTime.now()
        )
        coEvery { providerManager.fetchProviderOrNull(session) } returns sessionProvider
        coEvery { providerManager.buildProviderNonceOrNull(sessionProvider) } returns null
        every { providerConfigManager.isDeclared(provider.id) } returns true
        coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider

        val exception = assertThrows<BusinessException> {
            manager.signInOrSignUpUsingProvider(
                session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri,
                authorizeCode = "code", observedRequest = observedRequestOf()
            )
        }

        assertEquals("flow.web_oauth2_provider.missing_nonce", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { manager.fetchTokens(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse an authentication older than the authorization accepts`() = runTest {
        val provider = createProvider()
        val session = signingIn()
        stubProviderCallbackChain(
            session, provider, "sub-123", existingUserInfo = null,
            maxAge = Duration.ofMinutes(5), authenticationDate = LocalDateTime.now().minusMinutes(10), refused = true
        )

        val exception = assertThrows<BusinessException> {
            manager.signInOrSignUpUsingProvider(
                session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )
        }

        assertEquals("provider.authentication_too_old", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
        coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
    }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse an authentication the provider dates nowhere where one is asked for`() =
        runTest {
            val provider = createProvider()
            val session = signingIn()
            stubProviderCallbackChain(
                session, provider, "sub-123", existingUserInfo = null,
                maxAge = Duration.ZERO, authenticationDate = null, refused = true
            )

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri,
                    authorizeCode = "code", observedRequest = observedRequestOf()
                )
            }

            assertEquals("provider.authentication_too_old", exception.detailsId)
        }

    /**
     * Run a callback signing an account in, its session serving an authorization asking for [maxAge], the person sent
     * to the provider at [sentAt] and the provider stating they authenticated at [authenticatedAt], and assert the
     * account is signed in at that moment.
     */
    private suspend fun assertSignedInAt(maxAge: Duration, authenticatedAt: LocalDateTime, sentAt: LocalDateTime) {
        val accountId = UUID.randomUUID()
        val provider = createProvider()
        val session = signingIn()
        val existingUserInfo = mockk<ProviderUserInfo> { every { userId } returns accountId }
        val rawUserInfo = stubProviderCallbackChain(
            session, provider, "sub-123", existingUserInfo,
            maxAge = maxAge, authenticationDate = authenticatedAt, sentAt = sentAt
        )
        val signedIn = mockk<OnGoingInteractiveFlowSession> { every { id } returns UUID.randomUUID() }
        coJustRun { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }
        coEvery { sessionManager.setAuthenticatedUserId(session, accountId, signedUp = false) } returns signedIn
        coJustRun {
            authorizationManager.setAuthenticationDate(
                signedIn,
                passwordId = null,
                authenticationDate = authenticatedAt
            )
        }

        val result = manager.signInOrSignUpUsingProvider(
            session, currentOf(InteractiveFlowStep.SIGN_IN), provider.id, redirectUri, authorizeCode = "code",
            observedRequest = observedRequestOf()
        )

        assertSame(signedIn, result)
    }

    @Test
    fun `signInOrSignUpUsingProvider - Sign in at the moment the provider states, within the age asked for`() =
        runTest {
            assertSignedInAt(
                maxAge = Duration.ZERO,
                authenticatedAt = LocalDateTime.now().minusSeconds(30),
                sentAt = LocalDateTime.now()
            )
        }

    @Test
    fun `signInOrSignUpUsingProvider - Count the age from when the person was sent, however long they stayed`() =
        runTest {
            assertSignedInAt(
                maxAge = Duration.ZERO,
                authenticatedAt = LocalDateTime.now().minusMinutes(9),
                sentAt = LocalDateTime.now().minusMinutes(10)
            )
        }

    @Test
    fun `signInOrSignUpUsingProvider - Accept any authentication under a max_age no date can be counted back by`() =
        runTest {
            assertSignedInAt(
                maxAge = Duration.ofSeconds(Long.MAX_VALUE),
                authenticatedAt = LocalDateTime.now().minusYears(10),
                sentAt = LocalDateTime.now()
            )
        }

    /**
     * The identifier claims this deployment configures, each spelling an asserted value as [foldedEmail],
     * so that a test turns on what the link does with a stored spelling rather than on how one is reached.
     */
    private fun assertedIdentifierClaims(vararg claimIds: String) {
        every { uncheckedAuthConfig.identifierClaims } returns claimIds.toList()
        every { claimManager.listIdentifierClaims() } returns claimIds.map { claimId ->
            mockk<EnabledClaim> { every { id } returns claimId }
        }
        every { collectedClaimManager.getFoldedValueOf(any(), email) } returns foldedEmail
    }

    @Test
    @Suppress("MaxLineLength")
    fun `signInOrSignUpUsingProvider - Prove the linked provider account on a re-authentication without establishing identity`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val observedRequest = observedRequestOf()
            val existingUserInfo = mockk<ProviderUserInfo> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
            val reauthentication = reauthenticating(session, userId)
            val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)
            coJustRun { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }
            coEvery {
                reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest)
            } returns session

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequest
            )

            assertSame(session, result)
            coVerify { reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest) }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `signInOrSignUpUsingProvider - Answer the session the proof signed in on a re-authentication in front of a sign-in`() =
        runTest {
            val accountId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { userId } returns null }
            val signedIn = mockk<OnGoingInteractiveFlowSession>()
            val observedRequest = observedRequestOf()
            val existingUserInfo = mockk<ProviderUserInfo> { every { userId } returns accountId }
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
            val reauthentication = reauthenticating(session, accountId)
            val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)
            coJustRun { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }
            coEvery {
                reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest)
            } returns signedIn

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequest
            )

            // The proof signs the named account in; the plain sign-in below it, which would set the session's
            // user and stamp the authorization itself, is not reached.
            assertSame(signedIn, result)
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify(exactly = 0) { authorizationManager.setAuthenticationDate(any(), any()) }
            coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `signInOrSignUpUsingProvider - Reject an identity linked to no account on a re-authentication in front of a sign-in`() =
        runTest {
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { userId } returns null }
            stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            reauthenticating(session, UUID.randomUUID())
            val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            // Not the sign-up it would be without the gate: no account is created for the identity.
            assertEquals("provider.not_linked", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
            coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Reject on a re-authentication a provider account linked to a different user`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val existingUserInfo = mockk<ProviderUserInfo> { every { this@mockk.userId } returns UUID.randomUUID() }
            stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
            reauthenticating(session, userId)
            val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )
            }

            assertEquals("provider.not_linked", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify(exactly = 0) { providerClaimsManager.refreshUserInfo(any(), any()) }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `signInOrSignUpUsingProvider - Do not establish or switch identity when a later step is active after re-auth`() =
        runTest {
            // Regression for the confirm-never-establish gap: once REAUTHENTICATION has resolved and a later
            // step (e.g. MFA_CHALLENGE) is active, a provider round-trip must NOT fall through to the
            // establish path and switch the already-fixed session user.
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val existingUserInfo = mockk<ProviderUserInfo>()
            stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
            val current = currentOf(InteractiveFlowStep.MFA_CHALLENGE)

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify(exactly = 0) { reauthenticationManager.markAccountProven(any(), any(), any(), any()) }
            coVerify(exactly = 0) { providerClaimsManager.refreshUserInfo(any(), any()) }
        }

    @Test
    @Suppress("MaxLineLength")
    fun `signInOrSignUpUsingProvider - Establish nothing while a re-authentication not yet current names the account`() =
        runTest {
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { userId } returns null
                every { steps } returns listOf(
                    InteractiveFlowStep.PASSWORD_RESET,
                    InteractiveFlowStep.REAUTHENTICATION,
                    InteractiveFlowStep.LINK_PROVIDER,
                    InteractiveFlowStep.SIGN_IN
                )
            }
            stubProviderCallbackChain(session, provider, "sub-123", null)
            val current = currentOf(InteractiveFlowStep.PASSWORD_RESET)

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
        }

    @Test
    fun `authorizeWithProvider - Reject a provider that is not the link target under LINK_PROVIDER`() = runTest {
        val userId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
        val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(sessionId = UUID.randomUUID(), providerId = "other-provider")

        val exception = assertThrows<BusinessException> {
            manager.authorizeWithProvider(session, current, provider.id, redirectUri)
        }

        assertEquals("flow.link_provider.wrong_provider", exception.detailsId)
        assertTrue(exception.recoverable)
        coVerify(exactly = 0) { providerManager.setProvider(any(), any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `authorizeWithProvider - Reject a provider not linked to the account a re-authentication in front of a sign-in names`() =
        runTest {
            val accountId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { userId } returns null
                every { steps } returns listOf(
                    InteractiveFlowStep.REAUTHENTICATION,
                    InteractiveFlowStep.LINK_PROVIDER,
                    InteractiveFlowStep.SIGN_IN
                )
            }
            coEvery { providerConfigManager.findByIdAndCheckEnabled(provider.id) } returns provider
            val current = currentOf(InteractiveFlowStep.REAUTHENTICATION)
            coEvery { reauthenticationManager.fetchReauthenticationOrNull(session) } returns
                InteractiveFlowSessionStepReauthentication(sessionId = UUID.randomUUID(), userId = accountId)
            coEvery { providerClaimsManager.checkLinkedTo(accountId, provider.id) } throws notLinked(provider)

            val exception = assertThrows<BusinessException> {
                manager.authorizeWithProvider(session, current, provider.id, redirectUri)
            }

            // With nobody signed in, the round trip would otherwise be a plain sign-in where any provider goes.
            assertEquals("provider.not_linked", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { providerManager.setProvider(any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Link the resolved provider to the fixed user`() = runTest {
        val userId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
        linkingAnyIdentity(session)
        val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) } returns mockk()

        val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

        assertSame(session, result)
        coVerify { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) }
        assertTrue(metrics.pointsOrEmpty(AUTHENTICATION_ATTEMPTS).isEmpty(), "linking a provider signs nobody in")
    }

    @Test
    fun `signInOrSignUpUsingProvider - Count a callback that created the account as a sign-up`() = runTest {
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { steps } returns listOf(InteractiveFlowStep.SIGN_IN)
        }
        val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
        val current = currentOf(InteractiveFlowStep.SIGN_IN)
        val createdId = UUID.randomUUID()
        coEvery { establisher.establishNewProviderUser(session, provider, rawUserInfo) } returns
            ProviderUserEstablishment.Established(userId = createdId)
        val updatedSession = mockk<OnGoingInteractiveFlowSession> { every { id } returns UUID.randomUUID() }
        coEvery { sessionManager.setAuthenticatedUserId(session, createdId, signedUp = true) } returns updatedSession
        coJustRun { userSecurityContextManager.markProven(any(), any()) }
        coJustRun { authorizationManager.setAuthenticationDate(updatedSession, passwordId = null) }

        manager.signInOrSignUpUsingProvider(
            session, current, provider.id, redirectUri, authorizeCode = "code",
            observedRequest = observedRequestOf()
        )

        assertEquals(
            1,
            metrics.value(
                AUTHENTICATION_ATTEMPTS,
                attributes(
                    "method" to "provider",
                    "provider_id" to provider.id,
                    "kind" to "sign_up",
                    "outcome" to "success"
                )
            )
        )
    }

    @Test
    fun `signInOrSignUpUsingProvider - Sign in on a session establishing its account by signing up`() = runTest {
        val accountId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
            every { steps } returns listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            )
        }
        val existingUserInfo = mockk<ProviderUserInfo> { every { userId } returns accountId }
        val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
        val current = currentOf(InteractiveFlowStep.SIGN_UP)
        val signedIn = mockk<OnGoingInteractiveFlowSession> { every { id } returns UUID.randomUUID() }
        coJustRun { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }
        coEvery { sessionManager.setAuthenticatedUserId(session, accountId, signedUp = false) } returns signedIn
        coJustRun { authorizationManager.setAuthenticationDate(signedIn, passwordId = null) }

        val result = manager.signInOrSignUpUsingProvider(
            session, current, provider.id, redirectUri, authorizeCode = "code",
            observedRequest = observedRequestOf()
        )

        assertSame(signedIn, result)
        coVerify(exactly = 0) { establisher.establishNewProviderUser(any(), any(), any()) }
    }

    @Test
    fun `signInOrSignUpUsingProvider - Sign nobody in where the identity collided with an existing account`() =
        runTest {
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { userId } returns null
                every { steps } returns listOf(InteractiveFlowStep.SIGN_IN)
            }
            val gated = mockk<OnGoingInteractiveFlowSession>()
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            val current = currentOf(InteractiveFlowStep.SIGN_IN)
            coEvery { establisher.establishNewProviderUser(session, provider, rawUserInfo) } returns
                ProviderUserEstablishment.Gated(gated)

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            // The gates the establisher put in front of the authorization are what the person goes to next;
            // nobody is signed in, and no credential is proven, until they prove the existing account.
            assertSame(gated, result)
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify(exactly = 0) { userSecurityContextManager.markProven(any(), any()) }
            coVerify(exactly = 0) { authorizationManager.setAuthenticationDate(any(), any()) }
            assertEquals(
                1,
                metrics.value(
                    AUTHENTICATION_ATTEMPTS,
                    attributes(
                        "method" to "provider",
                        "provider_id" to provider.id,
                        "kind" to "sign_in",
                        "outcome" to "success"
                    )
                )
            )
        }

    @Test
    fun `signInOrSignUpUsingProvider - Refuse another identity at the provider on a link bound to a subject`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            stubProviderCallbackChain(session, provider, "sub-other", existingUserInfo = null)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            coEvery {
                linkProviderManager.fetchLinkProviderOrNull(session)
            } returns InteractiveFlowSessionStepLinkProvider(
                sessionId = UUID.randomUUID(),
                providerId = provider.id,
                subject = "sub-123"
            )

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.link_provider.wrong_subject", exception.detailsId)
            assertTrue(exception.recoverable)
            assertEquals(provider.id, exception.values["providerId"])
            coVerify(exactly = 0) { objectLockRepository.lock(any()) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Link that identity on a link bound to a subject`() = runTest {
        val userId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
        val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns InteractiveFlowSessionStepLinkProvider(
            sessionId = UUID.randomUUID(),
            providerId = provider.id,
            subject = "sub-123"
        )
        every { claimManager.listIdentifierClaims() } returns emptyList()
        coEvery { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) } returns mockk()

        val result = manager.signInOrSignUpUsingProvider(
            session, current, provider.id, redirectUri, authorizeCode = "code",
            observedRequest = observedRequestOf()
        )

        assertSame(session, result)
        coVerify { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) }
    }

    @Test
    fun `signInOrSignUpUsingProvider - Link nothing again when the subject is already linked to this user`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val existingUserInfo = mockk<ProviderUserInfo> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            every { claimManager.listIdentifierClaims() } returns emptyList()
            coJustRun { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            coVerify { providerClaimsManager.refreshUserInfo(existingUserInfo, rawUserInfo) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Fail the link hard when the subject is linked to another account`() = runTest {
        val userId = UUID.randomUUID()
        val provider = createProvider()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        val existingUserInfo = mockk<ProviderUserInfo> { every { this@mockk.userId } returns UUID.randomUUID() }
        stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo)
        linkingAnyIdentity(session)
        val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
        every { claimManager.listIdentifierClaims() } returns emptyList()

        val exception = assertThrows<BusinessException> {
            manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )
        }

        assertEquals("flow.link_provider.subject_conflict", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
    }

    @Test
    fun `signInOrSignUpUsingProvider - Fail the link hard when an identifier value is owned by another account`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            assertedIdentifierClaims(OpenIdConnectClaimId.EMAIL)
            coEvery {
                userManager.findTakenIdentifierOrNull(
                    userId,
                    listOf(OpenIdConnectClaimId.EMAIL),
                    mapOf(OpenIdConnectClaimId.EMAIL to foldedEmail)
                )
            } returns TakenIdentifier(claimId = OpenIdConnectClaimId.EMAIL, userId = ownerId)

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.link_provider.identifier_conflict", exception.detailsId)
            assertEquals(OpenIdConnectClaimId.EMAIL, exception.values["claim"])
            assertEquals(ownerId.toString(), exception.values["userId"])
            assertFalse(exception.recoverable)
            coVerify { objectLockRepository.lock(LockKey.IdentifierValue(foldedEmail).stripe) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Compare on a link the spelling the claim cleans the asserted value to`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            stubProviderCallbackChain(
                session, provider, "sub-123", existingUserInfo = null, assertedEmail = "User@Example.COM"
            )
            linkingAnyIdentity(session)
            val emailClaim = mockk<EnabledClaim> { every { id } returns OpenIdConnectClaimId.EMAIL }
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            every { uncheckedAuthConfig.identifierClaims } returns listOf(OpenIdConnectClaimId.EMAIL)
            every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
            every { collectedClaimManager.getFoldedValueOf(emailClaim, "User@Example.COM") } returns foldedEmail
            coEvery {
                userManager.findTakenIdentifierOrNull(
                    userId,
                    listOf(OpenIdConnectClaimId.EMAIL),
                    mapOf(OpenIdConnectClaimId.EMAIL to foldedEmail)
                )
            } returns TakenIdentifier(claimId = OpenIdConnectClaimId.EMAIL, userId = ownerId)

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            // An account holding the address in the spelling this server stores owns it whatever case the
            // provider asserts it in, and the promotion racing this link waits on the same stripe.
            assertEquals("flow.link_provider.identifier_conflict", exception.detailsId)
            coVerify { objectLockRepository.lock(LockKey.IdentifierValue(foldedEmail).stripe) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Ask on a link the conflict against the session's own account`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            assertedIdentifierClaims(OpenIdConnectClaimId.EMAIL)
            coEvery { userManager.findTakenIdentifierOrNull(userId, any(), any()) } returns null
            coEvery { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) } returns mockk()

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            // Naming the session's own account is what exempts an address it already holds — the end-user
            // linking a provider to the account they opened with that same address. Which of the rows found
            // count as its own is UserManagerTest's.
            coVerify {
                userManager.findTakenIdentifierOrNull(
                    userId,
                    listOf(OpenIdConnectClaimId.EMAIL),
                    mapOf(OpenIdConnectClaimId.EMAIL to foldedEmail)
                )
            }
            coVerify { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Check on a link the identifier claims the provider does assert`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            assertedIdentifierClaims(OpenIdConnectClaimId.EMAIL, OpenIdConnectClaimId.PHONE_NUMBER)
            coEvery {
                userManager.findTakenIdentifierOrNull(userId, any(), any())
            } returns TakenIdentifier(claimId = OpenIdConnectClaimId.EMAIL, userId = ownerId)

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.link_provider.identifier_conflict", exception.detailsId)
            assertEquals(OpenIdConnectClaimId.EMAIL, exception.values["claim"])
            // The number the provider is silent about is no reason to skip the address it did assert, and
            // every configured claim is still searched: an account holding that address under either of
            // them owns it.
            coVerify {
                userManager.findTakenIdentifierOrNull(
                    userId,
                    listOf(OpenIdConnectClaimId.EMAIL, OpenIdConnectClaimId.PHONE_NUMBER),
                    mapOf(OpenIdConnectClaimId.EMAIL to foldedEmail)
                )
            }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Fail the link hard when another account took the subject under the lock`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val takenSince = mockk<ProviderUserInfo> { every { this@mockk.userId } returns UUID.randomUUID() }
            stubProviderCallbackChain(
                session, provider, "sub-123", existingUserInfo = null, committedSince = takenSince
            )
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            every { claimManager.listIdentifierClaims() } returns emptyList()

            val exception = assertThrows<BusinessException> {
                manager.signInOrSignUpUsingProvider(
                    session, current, provider.id, redirectUri, authorizeCode = "code",
                    observedRequest = observedRequestOf()
                )
            }

            assertEquals("flow.link_provider.subject_conflict", exception.detailsId)
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Refresh the link when this account took the subject under the lock`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val linkedSince = mockk<ProviderUserInfo> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(
                session, provider, "sub-123", existingUserInfo = null, committedSince = linkedSince
            )
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            every { claimManager.listIdentifierClaims() } returns emptyList()
            coJustRun { providerClaimsManager.refreshUserInfo(linkedSince, rawUserInfo) }

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            coVerify { providerClaimsManager.refreshUserInfo(linkedSince, rawUserInfo) }
            coVerify(exactly = 0) { providerClaimsManager.saveUserInfo(any(), any(), any(), any()) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Hold on a link the identifier values its conflict check compares`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(session, provider, "sub-123", existingUserInfo = null)
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            assertedIdentifierClaims(OpenIdConnectClaimId.EMAIL)
            coEvery { userManager.findTakenIdentifierOrNull(userId, any(), any()) } returns null
            coEvery { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) } returns mockk()

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            // The address as well as the subject: the promotion this has to be excluded from commits an
            // account holding that address, and the key it takes names the address.
            coVerify { objectLockRepository.lock(LockKey.ProviderSubject(provider.id, "sub-123").stripe) }
            coVerify { objectLockRepository.lock(LockKey.IdentifierValue(foldedEmail).stripe) }
        }

    @Test
    fun `signInOrSignUpUsingProvider - Hold on a link no identifier value when the provider asserts none`() =
        runTest {
            val userId = UUID.randomUUID()
            val provider = createProvider()
            val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
            val rawUserInfo = stubProviderCallbackChain(
                session, provider, "sub-123", existingUserInfo = null, assertedEmail = null
            )
            linkingAnyIdentity(session)
            val current = currentOf(InteractiveFlowStep.LINK_PROVIDER)
            every { claimManager.listIdentifierClaims() } returns listOf(
                mockk { every { id } returns OpenIdConnectClaimId.EMAIL }
            )
            coEvery { providerClaimsManager.saveUserInfo(provider, userId, null, rawUserInfo) } returns mockk()

            val result = manager.signInOrSignUpUsingProvider(
                session, current, provider.id, redirectUri, authorizeCode = "code",
                observedRequest = observedRequestOf()
            )

            assertSame(session, result)
            // userManager is left unstubbed: a provider asserting none of the configured identifier claims
            // offers nothing to compare, so reaching the write is proof it was never asked — and a key over
            // a check that did not run would make a promotion wait for nothing. One row, and it is the
            // subject's: naming a stripe that must not be taken would say nothing about a key built from
            // some other spelling.
            coVerify(exactly = 1) { objectLockRepository.lock(any()) }
            coVerify { objectLockRepository.lock(LockKey.ProviderSubject(provider.id, "sub-123").stripe) }
        }
}
