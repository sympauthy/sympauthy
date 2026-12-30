package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.authorization.RequestedClaimsManager
import com.sympauthy.business.authorization.UncheckedAuthorizationRequest
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientRedirectUriManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.invitation.Invitation
import com.sympauthy.business.invitation.InvitationManager
import com.sympauthy.business.invitation.LockedClaim
import com.sympauthy.business.invitation.ProposedClaim
import com.sympauthy.business.oauth2.OAuth2ErrorCode
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeEntity
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeRepository
import com.sympauthy.platform.telemetry.FlowMetrics
import com.sympauthy.platform.telemetry.Outcome
import io.micronaut.http.HttpStatus
import io.mockk.*
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class OAuth2AuthorizeInteractiveFlowTypeManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationFlowManager: AuthorizationFlowManager

    @MockK
    lateinit var oauth2Repository: InteractiveFlowSessionTypeOAuth2AuthorizeRepository

    @MockK
    lateinit var oauth2Mapper: InteractiveFlowSessionTypeOAuth2AuthorizeMapper

    @MockK
    lateinit var requestedClaimsManager: RequestedClaimsManager

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var scopeManager: ScopeManager

    @MockK
    lateinit var clientRedirectUriManager: ClientRedirectUriManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    @MockK
    lateinit var flowMetrics: FlowMetrics

    @SpyK
    @InjectMockKs
    lateinit var manager: OAuth2AuthorizeInteractiveFlowTypeManager

    private val invitationDisabled = businessExceptionOf("invitation.disabled")

    @Test
    fun `recordTemporarilyUnavailable - Count the request as started and refused with temporarily_unavailable`() =
        runTest {
            val client = mockk<Client>()
            every { client.id } returns "client"
            coEvery { clientManager.parseRequestedClient("client") } returns client
            every { flowMetrics.recordStarted(any(), any(), any()) } returns Unit

            manager.recordTemporarilyUnavailable(unavailableRequest(clientId = "client"))

            verify {
                flowMetrics.recordStarted("oauth2_authorize", "client", Outcome.Error("temporarily_unavailable"))
            }
        }

    @Test
    fun `recordTemporarilyUnavailable - Count a request for an unknown client without its id`() = runTest {
        coEvery { clientManager.parseRequestedClient("unknown") } throws businessExceptionOf("client.unknown")
        every { flowMetrics.recordStarted(any(), any(), any()) } returns Unit

        manager.recordTemporarilyUnavailable(unavailableRequest(clientId = "unknown"))

        verify { flowMetrics.recordStarted("oauth2_authorize", null, Outcome.Error("temporarily_unavailable")) }
    }

    @Test
    fun `getTemporarilyUnavailableRedirectUriOrNull - Send the error and the state back to a validated redirect_uri`() =
        runTest {
            stubRedirectUri("https://client.example/callback")

            val uri = manager.getTemporarilyUnavailableRedirectUriOrNull(
                unavailableRequest(clientId = "client", redirectUri = "https://client.example/callback")
            )

            assertEquals(
                URI("https://client.example/callback?error=temporarily_unavailable&state=client-state"),
                uri
            )
        }

    @Test
    fun `getTemporarilyUnavailableRedirectUriOrNull - Echo an empty state as the client sent it`() = runTest {
        stubRedirectUri("https://client.example/callback")

        val uri = manager.getTemporarilyUnavailableRedirectUriOrNull(
            unavailableRequest(clientId = "client", redirectUri = "https://client.example/callback", state = "")
        )

        assertEquals(URI("https://client.example/callback?error=temporarily_unavailable&state="), uri)
    }

    @Test
    fun `getTemporarilyUnavailableRedirectUriOrNull - Send no state holding a NUL character back`() = runTest {
        stubRedirectUri("https://client.example/callback")

        val uri = manager.getTemporarilyUnavailableRedirectUriOrNull(
            unavailableRequest(clientId = "client", redirectUri = "https://client.example/callback", state = "a\u0000b")
        )

        assertEquals(URI("https://client.example/callback?error=temporarily_unavailable"), uri)
    }

    @Test
    fun `getTemporarilyUnavailableRedirectUriOrNull - Answer null for an unknown client`() = runTest {
        coEvery { clientManager.parseRequestedClient("unknown") } throws businessExceptionOf("client.unknown")

        assertNull(manager.getTemporarilyUnavailableRedirectUriOrNull(unavailableRequest(clientId = "unknown")))
    }

    @Test
    fun `getTemporarilyUnavailableRedirectUriOrNull - Answer null for a redirect_uri the client does not allow`() =
        runTest {
            val client = mockk<Client>()
            coEvery { clientManager.parseRequestedClient("client") } returns client
            every {
                clientRedirectUriManager.parseRequestedRedirectUri(client, "https://attacker.example")
            } throws businessExceptionOf("client.redirect_uri.invalid")

            assertNull(
                manager.getTemporarilyUnavailableRedirectUriOrNull(
                    unavailableRequest(clientId = "client", redirectUri = "https://attacker.example")
                )
            )
        }

    private fun stubRedirectUri(redirectUri: String) {
        val client = mockk<Client>()
        coEvery { clientManager.parseRequestedClient("client") } returns client
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, redirectUri) } returns URI(redirectUri)
    }

    private fun unavailableRequest(
        clientId: String,
        redirectUri: String? = null,
        state: String = "client-state"
    ) = UncheckedAuthorizationRequest(
        clientId = clientId,
        redirectUri = redirectUri,
        scopes = null,
        state = state,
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

    @Test
    fun `parseCodeChallenge - Return challenge and S256 method when both provided`() {
        val (challenge, method, error) = manager.parseCodeChallenge("test-challenge", "S256")

        assertEquals("test-challenge", challenge)
        assertEquals(CodeChallengeMethod.S256, method)
        assertNull(error)
    }

    @Test
    fun `parseCodeChallenge - Default to S256 when method not provided`() {
        val (challenge, method, error) = manager.parseCodeChallenge("test-challenge", null)

        assertEquals("test-challenge", challenge)
        assertEquals(CodeChallengeMethod.S256, method)
        assertNull(error)
    }

    @Test
    fun `parseCodeChallenge - Return error for unsupported method`() {
        val (challenge, method, error) = manager.parseCodeChallenge("test-challenge", "plain")

        assertNull(challenge)
        assertNull(method)
        assertNotNull(error)
        assertEquals("authorize.pkce.unsupported_method", error!!.detailsId)
    }

    @Test
    fun `parseCodeChallenge - Return error when code_challenge is missing`() {
        val (challenge, method, error) = manager.parseCodeChallenge(null, null)

        assertNull(challenge)
        assertNull(method)
        assertNotNull(error)
        assertEquals("authorize.pkce.missing_code_challenge", error!!.detailsId)
    }

    @Test
    fun `parseCodeChallenge - Return error when code_challenge holds a NUL character`() {
        val (challenge, method, error) = manager.parseCodeChallenge("test\u0000challenge", "S256")

        assertNull(challenge)
        assertNull(method)
        assertEquals("authorize.parameter.invalid_character", error?.detailsId)
        assertEquals("code_challenge", error?.values?.get("parameter"))
    }

    @Test
    fun `checkStorableParameter - Accept any value, a blank one and none included`() {
        assertNull(manager.checkStorableParameter("state", "xyz"))
        assertNull(manager.checkStorableParameter("state", ""))
        assertNull(manager.checkStorableParameter("state", null))
    }

    @Test
    fun `checkStorableParameter - Refuse a value holding a NUL character`() {
        val error = manager.checkStorableParameter("nonce", "a\u0000b")

        assertEquals("authorize.parameter.invalid_character", error?.detailsId)
        assertEquals("nonce", error?.values?.get("parameter"))
    }

    @Test
    fun `checkRequestObject - Accept a request carrying no request object`() {
        assertNull(manager.checkRequestObject(null, null))
    }

    @Test
    fun `checkRequestObject - Treat a value sent empty as not sent`() {
        assertNull(manager.checkRequestObject("", ""))
    }

    @Test
    fun `checkRequestObject - Refuse a request object sent in request`() {
        val error = manager.checkRequestObject("eyJhbGciOiJub25lIn0.e30.", null)

        assertEquals("authorize.request.unsupported", error?.detailsId)
    }

    @Test
    fun `checkRequestObject - Refuse a request object referred to by request_uri`() {
        val error = manager.checkRequestObject(null, "https://client.example.com/request.jwt")

        assertEquals("authorize.request_uri.unsupported", error?.detailsId)
    }

    @Test
    fun `parseMaxAge - Accept a non-negative number of seconds`() {
        assertEquals(Duration.ofSeconds(300) to null, manager.parseMaxAge("300"))
    }

    @Test
    fun `parseMaxAge - Accept zero, which asks for an authentication of this moment`() {
        assertEquals(Duration.ZERO to null, manager.parseMaxAge("0"))
    }

    @Test
    fun `parseMaxAge - Accept the parameter not being sent at all`() {
        assertEquals(null to null, manager.parseMaxAge(null))
    }

    @Test
    fun `parseMaxAge - Treat a value sent empty as not sent`() {
        assertEquals(null to null, manager.parseMaxAge(""))
    }

    @Test
    fun `parseMaxAge - Refuse a value that is not a number`() {
        val (maxAge, error) = manager.parseMaxAge("abc")

        assertNull(maxAge)
        assertNotNull(error)
        assertEquals("authorize.max_age.invalid", error!!.detailsId)
        assertEquals("abc", error.values["maxAge"])
    }

    @Test
    fun `parseMaxAge - Refuse a negative number of seconds`() {
        val (maxAge, error) = manager.parseMaxAge("-1")

        assertNull(maxAge)
        assertNotNull(error)
        assertEquals("authorize.max_age.invalid", error!!.detailsId)
    }

    @Test
    fun `parsePromptValues - Keep each value as written, dropping an empty one and a repeated one`() {
        assertEquals(setOf("none", "NONE"), manager.parsePromptValues("none  NONE none"))
    }

    @Test
    fun `parsePromptValues - Treat a value sent empty or of spaces only as not sent`() {
        assertEquals(emptySet<String>(), manager.parsePromptValues(null))
        assertEquals(emptySet<String>(), manager.parsePromptValues(""))
        assertEquals(emptySet<String>(), manager.parsePromptValues("   "))
    }

    @Test
    fun `checkPrompt - Accept none alone`() {
        assertNull(manager.checkPrompt(setOf("none")))
    }

    @Test
    fun `checkPrompt - Accept values without none, whether this server understands them or not`() {
        assertNull(manager.checkPrompt(setOf("login", "select_account", "consent")))
    }

    @Test
    fun `checkPrompt - Refuse none beside another value`() {
        val error = manager.checkPrompt(setOf("none", "login"))

        assertNotNull(error)
        assertEquals("authorize.prompt.none_with_other_values", error!!.detailsId)
        assertEquals("none login", error.values["prompt"])
    }

    @Test
    fun `checkPrompt - Refuse none beside a value this server does not understand`() {
        assertEquals("authorize.prompt.none_with_other_values", manager.checkPrompt(setOf("none", "NONE"))?.detailsId)
    }

    @Test
    fun `checkLoginRequired - Refuse none alone`() {
        assertEquals("authorize.prompt.login_required", manager.checkLoginRequired(setOf("none"))?.detailsId)
    }

    @Test
    fun `checkLoginRequired - Accept login, select_account and no value at all`() {
        assertNull(manager.checkLoginRequired(setOf("login", "select_account")))
        assertNull(manager.checkLoginRequired(emptySet()))
    }

    @Test
    fun `checkConsentRequired - Refuse prompt=consent asking a consentable scope of a flow with no consent page`() {
        val flow = mockk<InteractiveFlow> { every { consentUri } returns null }

        val error = manager.checkConsentRequired(true, listOf(ConsentableUserScope("profile")), flow)

        assertEquals("authorize.prompt.consent_required", error?.detailsId)
    }

    @Test
    fun `checkConsentRequired - Accept prompt=consent where the flow declares a consent page`() {
        val flow = mockk<InteractiveFlow> {
            every { consentUri } returns URI.create("https://flow.example.com/consent")
        }

        assertNull(manager.checkConsentRequired(true, listOf(ConsentableUserScope("profile")), flow))
    }

    @Test
    fun `checkConsentRequired - Accept a request asking no consentable scope, or not carrying prompt=consent`() {
        val flow = mockk<InteractiveFlow> { every { consentUri } returns null }
        val offlineAccess = GrantableUserScope("offline_access", publishedIn = emptySet())

        assertNull(manager.checkConsentRequired(true, listOf(offlineAccess), flow))
        assertNull(manager.checkConsentRequired(false, listOf(ConsentableUserScope("profile")), flow))
    }

    @Test
    fun `parseUiLocales - Keep every well-formed tag as written, in order, a repeated one each time`() {
        assertEquals(listOf("fr-CA", "fr", "en"), manager.parseUiLocales("fr-CA fr en"))
        assertEquals(listOf("FR-ca", "fr", "FR"), manager.parseUiLocales("FR-ca fr FR"))
    }

    @Test
    fun `parseUiLocales - Keep the tags RFC 5646 calls well-formed whether or not they are registered`() {
        val tags = listOf(
            "zh-Hant-TW", "sr-Latn-RS", "es-419", "de-CH-1901", "sl-rozaj-biske", "zh-yue-HK",
            "en-US-u-ca-gregory", "en-a-bbb-x-a-ccc", "x-whatever", "qaa-Qaaa-QM-x-southern",
            "i-klingon", "en-GB-oed", "art-lojban", "xyzzy"
        )

        assertEquals(tags, manager.parseUiLocales(tags.joinToString(" ")))
    }

    @Test
    fun `parseUiLocales - Drop a malformed tag and the range star, keeping the rest in order`() {
        assertEquals(listOf("fr", "en"), manager.parseUiLocales("fr @@ * en"))
        assertEquals(
            emptyList<String>(),
            manager.parseUiLocales("e en_US fr- -fr toolongtag en-x en-a de-19x i-unknown")
        )
    }

    @Test
    fun `parseUiLocales - Drop a tag holding a letter outside ASCII`() {
        assertEquals(listOf("en"), manager.parseUiLocales("ſv Ko İt en-Ka en"))
    }

    @Test
    fun `parseUiLocales - Read a tag of thousands of subtags without failing`() {
        val longTag = "en-x" + "-a".repeat(5000)

        assertEquals(listOf(longTag, "fr"), manager.parseUiLocales("$longTag $longTag-! fr"))
    }

    @Test
    fun `parseUiLocales - Name no language where the value holds no well-formed tag`() {
        assertEquals(emptyList<String>(), manager.parseUiLocales("@@"))
        assertEquals(emptyList<String>(), manager.parseUiLocales(""))
        assertEquals(emptyList<String>(), manager.parseUiLocales(null))
    }

    private val defaultFlow = mockk<InteractiveFlow>()

    private fun setupDefaultFlow() {
        coEvery { authorizationFlowManager.getDefaultInteractiveFlow() } returns defaultFlow
        setupNoRequestedClaims()
    }

    /**
     * Every `startAuthorizationWith` passes the `claims` parameter through [ClaimManager], so a test that
     * is not about it still has to answer for one. The two that are re-stub the same matcher.
     */
    private fun setupNoRequestedClaims() {
        every { requestedClaimsManager.parseRequestedClaims(any()) } returns RequestedClaims.NONE
    }

    private fun setupValidClient(
        client: Client,
        scopes: List<EnabledScope> = emptyList(),
        redirectUri: URI = URI("https://example.com/callback"),
        scopeRefusal: BusinessException? = null
    ) {
        coEvery { clientManager.parseRequestedClient(any()) } returns client
        if (scopeRefusal == null) {
            coEvery { scopeManager.parseRequestedScopes(client, any()) } returns scopes
        } else {
            coEvery { scopeManager.parseRequestedScopes(client, any()) } throws scopeRefusal
        }
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } returns redirectUri
    }

    @Test
    fun `startAuthorizationWith - Store error when client_id is null`() = runTest {
        val clientException = businessExceptionOf(detailsId = "client.parse_requested.missing")
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(null) } throws clientException
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = null,
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = null,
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

        assertEquals("client.parse_requested.missing", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Store error when client_id is unknown`() = runTest {
        val clientException = businessExceptionOf(detailsId = "client.invalid_client_id")
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient("unknown") } throws clientException
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = null,
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "unknown",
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

        assertEquals("client.invalid_client_id", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Keep the well-formed ui_locales on a session it fails`() = runTest {
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient("unknown") } throws
            businessExceptionOf(detailsId = "client.invalid_client_id")
        val uiLocalesSlot = slot<List<String>>()
        coEvery {
            manager.startOAuth2Session(
                client = null,
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                uiLocales = capture(uiLocalesSlot),
                error = isNull(inverse = true),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "unknown",
                redirectUri = null,
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = null,
                codeChallengeMethod = null,
                invitationToken = null,
                maxAge = null,
                claims = null,
                uiLocales = "fr @@ en",
                prompt = null,
                requestObject = null,
                requestObjectUri = null
            )
        )

        assertEquals(listOf("fr", "en"), uiLocalesSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Keep the client and the ui_locales on a session it fails for its scope`() =
        runTest {
            val client = mockk<Client> {
                every { authorizationFlow } returns null
                every { supportsGrantType(any()) } returns true
            }
            setupDefaultFlow()
            setupValidClient(client, scopeRefusal = businessExceptionOf(detailsId = "scope.unsupported"))
            val uiLocalesSlot = slot<List<String>>()
            coEvery {
                manager.startOAuth2Session(
                    client = client,
                    clientState = any(),
                    clientNonce = any(),
                    flow = any(),
                    scopes = any(),
                    redirectUri = any(),
                    codeChallenge = any(),
                    codeChallengeMethod = any(),
                    invitationId = any(),
                    uiLocales = capture(uiLocalesSlot),
                    error = isNull(inverse = true),
                    requestError = OAuth2ErrorCode.INVALID_SCOPE
                )
            } returns mockk()

            manager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "client",
                    redirectUri = "https://example.com/callback",
                    scopes = "openid unknown-scope",
                    state = null,
                    nonce = null,
                    codeChallenge = null,
                    codeChallengeMethod = null,
                    invitationToken = null,
                    maxAge = null,
                    claims = null,
                    uiLocales = "fr",
                    prompt = null,
                    requestObject = null,
                    requestObjectUri = null
                )
            )

            assertEquals(listOf("fr"), uiLocalesSlot.captured)
        }

    @Test
    fun `startAuthorizationWith - Use default flow when client has no authorizationFlow`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val flowSlot = slot<InteractiveFlow>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = capture(flowSlot),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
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

        assertSame(defaultFlow, flowSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Store scope error when scope is invalid`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(any()) } returns client
        coEvery {
            scopeManager.parseRequestedScopes(
                client,
                any()
            )
        } throws businessExceptionOf(detailsId = "scope.unsupported")
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } returns URI(
            "https://example.com/callback"
        )
        val errorSlot = slot<BusinessException?>()
        val requestErrorSlot = slot<OAuth2ErrorCode?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = captureNullable(requestErrorSlot)
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = "invalid_scope",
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

        assertEquals("scope.unsupported", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_SCOPE, requestErrorSlot.captured)
    }

    /**
     * Starts an authorization for a client carrying an invitation token, which the invitation manager refuses with
     * [refusal] or, where it is null, answers with a pending invitation, and answers the refusal recorded on the
     * session and the invitation stored on it.
     */
    private suspend fun startAuthorizationWithInvitation(
        refusal: BusinessException?
    ): Triple<BusinessException?, OAuth2ErrorCode?, UUID?> {
        val audience = Audience(
            id = "test-audience",
            tokenAudience = "test-audience",
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
            every { this@mockk.audience } returns audience
        }
        setupDefaultFlow()
        setupValidClient(client)
        if (refusal != null) {
            coEvery { invitationManager.validateToken("invitation-token", audience) } throws refusal
        } else {
            coEvery { invitationManager.validateToken("invitation-token", audience) } returns mockk<Invitation> {
                every { id } returns UUID.randomUUID()
            }
        }
        val errorSlot = slot<BusinessException?>()
        val requestErrorSlot = slot<OAuth2ErrorCode?>()
        val invitationIdSlot = slot<UUID?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = captureNullable(invitationIdSlot),
                error = captureNullable(errorSlot),
                requestError = captureNullable(requestErrorSlot)
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = "test-challenge",
                codeChallengeMethod = null,
                invitationToken = "invitation-token",
                maxAge = null,
                claims = null,
                uiLocales = null,
                prompt = null,
                requestObject = null,
                requestObjectUri = null
            )
        )

        return Triple(errorSlot.captured, requestErrorSlot.captured, invitationIdSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Fail the session with the refusal of the invitation`() = runTest {
        val refusal = businessExceptionOf("invitation.disabled")

        val (error, requestError, invitationId) = startAuthorizationWithInvitation(refusal)

        assertSame(refusal, error)
        assertEquals(OAuth2ErrorCode.INVALID_REQUEST, requestError)
        assertNull(invitationId)
    }

    @Test
    fun `startAuthorizationWith - Keep an invitation the invitation manager accepts`() = runTest {
        val (error, _, invitationId) = startAuthorizationWithInvitation(refusal = null)

        assertNull(error)
        assertNotNull(invitationId)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `startAuthorizationWith - Keep the redirect URI of a client not allowed the grant to answer unauthorized_client`() =
        runTest {
            val client = mockk<Client> {
                every { authorizationFlow } returns null
                every { supportsGrantType(GrantType.AUTHORIZATION_CODE) } returns false
            }
            val redirectUri = URI("https://example.com/callback")
            setupDefaultFlow()
            coEvery { clientManager.parseRequestedClient(any()) } returns client
            coEvery { scopeManager.parseRequestedScopes(client, any()) } returns emptyList()
            every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } returns redirectUri
            val errorSlot = slot<BusinessException?>()
            val requestErrorSlot = slot<OAuth2ErrorCode?>()
            coEvery {
                manager.startOAuth2Session(
                    client = client,
                    clientState = any(),
                    clientNonce = any(),
                    flow = any(),
                    scopes = any(),
                    redirectUri = redirectUri,
                    codeChallenge = any(),
                    codeChallengeMethod = any(),
                    invitationId = any(),
                    error = captureNullable(errorSlot),
                    requestError = captureNullable(requestErrorSlot)
                )
            } returns mockk()

            manager.startAuthorizationWith(
                UncheckedAuthorizationRequest(
                    clientId = "client",
                    redirectUri = "https://example.com/callback",
                    scopes = null,
                    state = null,
                    nonce = null,
                    codeChallenge = "challenge",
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

            assertEquals("authorize.unauthorized_grant_type", errorSlot.captured?.detailsId)
            assertEquals(OAuth2ErrorCode.UNAUTHORIZED_CLIENT, requestErrorSlot.captured)
        }

    @Test
    fun `startAuthorizationWith - Skip scope validation when client is null`() = runTest {
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(null) } throws businessExceptionOf(
            detailsId = "client.parse_requested.missing"
        )
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = null,
                redirectUri = null,
                scopes = "openid",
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

        coVerify(exactly = 0) { scopeManager.parseRequestedScopes(any(), any()) }
    }

    @Test
    fun `startAuthorizationWith - Store redirect_uri error when redirect_uri is blank`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(any()) } returns client
        coEvery { scopeManager.parseRequestedScopes(client, any()) } returns emptyList()
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } throws businessExceptionOf(
            detailsId = "client.redirect_uri.missing"
        )
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "",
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

        assertEquals("client.redirect_uri.missing", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Store the request object refusal ahead of a redirect_uri it may have carried`() =
        runTest {
            val client = mockk<Client> {
                every { authorizationFlow } returns null
                every { supportsGrantType(any()) } returns true
            }
            setupDefaultFlow()
            coEvery { clientManager.parseRequestedClient(any()) } returns client
            coEvery { scopeManager.parseRequestedScopes(client, any()) } returns emptyList()
            every {
                clientRedirectUriManager.parseRequestedRedirectUri(client, any())
            } throws businessExceptionOf(detailsId = "client.redirect_uri.missing")
            val errorSlot = slot<BusinessException?>()
            val requestErrorSlot = slot<OAuth2ErrorCode?>()
            coEvery {
                manager.startOAuth2Session(
                    client = any(),
                    clientState = any(),
                    clientNonce = any(),
                    flow = any(),
                    scopes = any(),
                    redirectUri = any(),
                    codeChallenge = any(),
                    codeChallengeMethod = any(),
                    invitationId = any(),
                    error = captureNullable(errorSlot),
                    requestError = captureNullable(requestErrorSlot)
                )
            } returns mockk()

            manager.startAuthorizationWith(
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
                    requestObjectUri = "https://client.example.com/request.jwt"
                )
            )

            assertEquals("authorize.request_uri.unsupported", errorSlot.captured?.detailsId)
            assertEquals(OAuth2ErrorCode.REQUEST_URI_NOT_SUPPORTED, requestErrorSlot.captured)
        }

    @Test
    fun `startAuthorizationWith - Skip redirect_uri validation when client is null`() = runTest {
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(null) } throws businessExceptionOf(
            detailsId = "client.parse_requested.missing"
        )
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = null,
                redirectUri = "https://example.com/callback",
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

        verify(exactly = 0) { clientRedirectUriManager.parseRequestedRedirectUri(any(), any()) }
    }

    @Test
    fun `startAuthorizationWith - Store PKCE error when code_challenge is missing`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(any()) } returns client
        coEvery { scopeManager.parseRequestedScopes(client, any()) } returns emptyList()
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } returns URI(
            "https://example.com/callback"
        )
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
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

        assertEquals("authorize.pkce.missing_code_challenge", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Refuse a state holding a NUL character ahead of PKCE, storing no state`() =
        runTest {
            val started = startWithStorableParameters(state = "a\u0000b", codeChallenge = null)

            assertNull(started.state)
            assertEquals("authorize.parameter.invalid_character", started.error?.detailsId)
            assertEquals("state", started.error?.values?.get("parameter"))
            assertEquals(OAuth2ErrorCode.INVALID_REQUEST, started.requestError)
        }

    @Test
    fun `startAuthorizationWith - Refuse a nonce holding a NUL character ahead of PKCE, storing no nonce`() =
        runTest {
            val started = startWithStorableParameters(state = "s", nonce = "a\u0000b", codeChallenge = null)

            assertEquals("s", started.state)
            assertNull(started.nonce)
            assertEquals("authorize.parameter.invalid_character", started.error?.detailsId)
            assertEquals("nonce", started.error?.values?.get("parameter"))
            assertEquals(OAuth2ErrorCode.INVALID_REQUEST, started.requestError)
        }

    @Test
    fun `startAuthorizationWith - Refuse a code_challenge holding a NUL character, storing no challenge`() =
        runTest {
            val started = startWithStorableParameters(state = "s", nonce = "n", codeChallenge = "a\u0000b")

            assertEquals("s", started.state)
            assertEquals("n", started.nonce)
            assertNull(started.codeChallenge)
            assertEquals("authorize.parameter.invalid_character", started.error?.detailsId)
            assertEquals("code_challenge", started.error?.values?.get("parameter"))
            assertEquals(OAuth2ErrorCode.INVALID_REQUEST, started.requestError)
        }

    /**
     * What [startAuthorizationWith][OAuth2AuthorizeInteractiveFlowTypeManager.startAuthorizationWith] hands to the
     * session it starts for a request of a valid client carrying [state], [nonce] and [codeChallenge].
     */
    private data class StartedWith(
        val state: String?,
        val nonce: String?,
        val codeChallenge: String?,
        val error: BusinessException?,
        val requestError: OAuth2ErrorCode?
    )

    private suspend fun startWithStorableParameters(
        state: String?,
        nonce: String? = null,
        codeChallenge: String?
    ): StartedWith {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val stateSlot = slot<String?>()
        val nonceSlot = slot<String?>()
        val challengeSlot = slot<String?>()
        val errorSlot = slot<BusinessException?>()
        val requestErrorSlot = slot<OAuth2ErrorCode?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = captureNullable(stateSlot),
                clientNonce = captureNullable(nonceSlot),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = captureNullable(challengeSlot),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = captureNullable(requestErrorSlot)
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = state,
                nonce = nonce,
                codeChallenge = codeChallenge,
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
        return StartedWith(
            state = stateSlot.captured,
            nonce = nonceSlot.captured,
            codeChallenge = challengeSlot.captured,
            error = errorSlot.captured,
            requestError = requestErrorSlot.captured
        )
    }

    @Test
    fun `startAuthorizationWith - Store code_challenge and S256 on valid PKCE request`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val challengeSlot = slot<String?>()
        val methodSlot = slot<CodeChallengeMethod?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = captureNullable(challengeSlot),
                codeChallengeMethod = captureNullable(methodSlot),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = "my-challenge",
                codeChallengeMethod = "S256",
                invitationToken = null,
                maxAge = null,
                claims = null,
                uiLocales = null,
                prompt = null,
                requestObject = null,
                requestObjectUri = null
            )
        )

        assertEquals("my-challenge", challengeSlot.captured)
        assertEquals(CodeChallengeMethod.S256, methodSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Report the client error before any other`() = runTest {
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(null) } throws businessExceptionOf(
            detailsId = "client.parse_requested.missing"
        )
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = null,
                redirectUri = "",
                scopes = "invalid",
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

        assertEquals("client.parse_requested.missing", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Use first error when multiple validations fail`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        coEvery { clientManager.parseRequestedClient(any()) } returns client
        coEvery {
            scopeManager.parseRequestedScopes(
                client,
                any()
            )
        } throws businessExceptionOf(detailsId = "scope.unsupported")
        every { clientRedirectUriManager.parseRequestedRedirectUri(client, any()) } throws businessExceptionOf(
            detailsId = "client.redirect_uri.missing"
        )
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "",
                scopes = "invalid",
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

        // Scope error comes before redirect_uri error in the listOfNotNull
        assertEquals("scope.unsupported", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Pass state to startOAuth2Session`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val stateSlot = slot<String?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = captureNullable(stateSlot),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = "my-state-value",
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

        assertEquals("my-state-value", stateSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Pass the claims the request asked for to startOAuth2Session`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val claims = """{"id_token":{"loyalty_tier":null}}"""
        val requested = RequestedClaims(idTokenClaimIds = setOf("loyalty_tier"), userInfoClaimIds = emptySet())
        every { requestedClaimsManager.parseRequestedClaims(any()) } returns requested
        val requestedSlot = slot<RequestedClaims>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                requestedClaims = capture(requestedSlot),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = null,
                codeChallengeMethod = null,
                invitationToken = null,
                maxAge = null,
                claims = claims,
                uiLocales = null,
                prompt = null,
                requestObject = null,
                requestObjectUri = null
            )
        )

        assertEquals(requested, requestedSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Store the refusal of a claims parameter it cannot read`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        every { requestedClaimsManager.parseRequestedClaims(any()) } throws businessExceptionOf(
            detailsId = "claim.parse_requested.invalid"
        )
        val errorSlot = slot<BusinessException?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                requestedClaims = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = captureNullable(errorSlot),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = "challenge",
                codeChallengeMethod = null,
                invitationToken = null,
                maxAge = null,
                claims = "not-json",
                uiLocales = null,
                prompt = null,
                requestObject = null,
                requestObjectUri = null
            )
        )

        assertEquals("claim.parse_requested.invalid", errorSlot.captured?.detailsId)
    }

    @Test
    fun `startAuthorizationWith - Refuse a request otherwise valid with login_required under prompt=none`() =
        runTest {
            val (errorSlot, requestErrorSlot) = startWithPrompt("none")

            assertEquals("authorize.prompt.login_required", errorSlot.captured?.detailsId)
            assertEquals(OAuth2ErrorCode.LOGIN_REQUIRED, requestErrorSlot.captured)
        }

    @Test
    fun `startAuthorizationWith - Store the refusal of another parameter ahead of login_required`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt("none", codeChallenge = null)

        assertEquals("authorize.pkce.missing_code_challenge", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_REQUEST, requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Store the refusal of the scope ahead of login_required`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt(
            "none", scopeRefusal = businessExceptionOf(detailsId = "scope.parse_requested.unsupported")
        )

        assertEquals("scope.parse_requested.unsupported", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_SCOPE, requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Store the refusal of max_age ahead of login_required`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt("none", maxAge = "-1")

        assertEquals("authorize.max_age.invalid", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_REQUEST, requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Refuse none beside another value with invalid_request`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt("none login")

        assertEquals("authorize.prompt.none_with_other_values", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_REQUEST, requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Store the refusal of another parameter ahead of none beside another value`() =
        runTest {
            val (errorSlot, _) = startWithPrompt("none login", maxAge = "-1")

            assertEquals("authorize.max_age.invalid", errorSlot.captured?.detailsId)
        }

    @Test
    fun `startAuthorizationWith - Store the refusal of the scope ahead of none beside another value`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt(
            "none login", scopeRefusal = businessExceptionOf(detailsId = "scope.parse_requested.unsupported")
        )

        assertEquals("scope.parse_requested.unsupported", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_SCOPE, requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Serve login and select_account as a request without prompt`() = runTest {
        val (errorSlot, requestErrorSlot) = startWithPrompt("login select_account")

        assertNull(errorSlot.captured)
        assertNull(requestErrorSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Keep login, select_account and max_age on the authorization`() = runTest {
        startWithPrompt("login select_account", maxAge = "300")

        assertEquals(Duration.ofSeconds(300), maxAgeSlot.captured)
        assertTrue(loginPromptedSlot.captured)
        assertTrue(selectAccountPromptedSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Keep neither login nor select_account where prompt holds neither`() = runTest {
        startWithPrompt("LOGIN")

        assertNull(maxAgeSlot.captured)
        assertFalse(loginPromptedSlot.captured)
        assertFalse(selectAccountPromptedSlot.captured)
    }

    @Test
    fun `startAuthorizationWith - Answer silent where prompt holds none, alone or beside another value`() =
        runTest {
            assertTrue(startWithPrompt("none").third.silent)
            assertTrue(startWithPrompt("login none").third.silent)
        }

    @Test
    fun `startAuthorizationWith - Answer not silent where prompt holds no none`() = runTest {
        assertFalse(startWithPrompt("NONE login").third.silent)
        assertFalse(startWithPrompt("login select_account").third.silent)
    }

    @Test
    fun `startAuthorizationWith - Open on the sign-up page where prompt holds create and the end-user may sign up`() =
        runTest {
            every { uncheckedAuthConfig.passwordEnabled } returns true
            every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")

            assertTrue(startWithPrompt("create", client = clientOfAudience(signUpEnabled = true)).third.opensOnSignUp)
        }

    @Test
    fun `startAuthorizationWith - Open on the sign-up page where create is beside login or select_account`() =
        runTest {
            every { uncheckedAuthConfig.passwordEnabled } returns true
            every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")

            val started = startWithPrompt(
                "login create select_account",
                client = clientOfAudience(signUpEnabled = true)
            )

            assertTrue(started.third.opensOnSignUp)
            assertNull(started.first.captured)
        }

    @Test
    fun `startAuthorizationWith - Do not open on the sign-up page where prompt holds no create`() = runTest {
        assertFalse(startWithPrompt("login CREATE").third.opensOnSignUp)
    }

    @Test
    fun `startAuthorizationWith - Ignore create where the audience does not let the end-user sign up uninvited`() =
        runTest {
            val (errorSlot, _, started) = startWithPrompt("create", client = clientOfAudience(signUpEnabled = false))

            assertFalse(started.opensOnSignUp)
            assertNull(errorSlot.captured)
        }

    @Test
    fun `startAuthorizationWith - Open on the sign-up page where only a provider lets the end-user sign up`() =
        runTest {
            every { uncheckedAuthConfig.passwordEnabled } returns false
            coEvery { providerManager.listEnabledProviders() } returns listOf(mockk<EnabledProvider>())
            every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")

            assertTrue(startWithPrompt("create", client = clientOfAudience(signUpEnabled = true)).third.opensOnSignUp)
        }

    @Test
    fun `startAuthorizationWith - Ignore create where neither a password nor a provider lets the end-user sign up`() =
        runTest {
            every { uncheckedAuthConfig.passwordEnabled } returns false
            coEvery { providerManager.listEnabledProviders() } returns emptyList()
            every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")

            assertFalse(
                startWithPrompt("create", client = clientOfAudience(signUpEnabled = true)).third.opensOnSignUp
            )
        }

    @Test
    fun `startAuthorizationWith - Ignore create where the flow declares no sign-up page`() = runTest {
        every { defaultFlow.signUpUri } returns null

        assertFalse(startWithPrompt("create", client = clientOfAudience(signUpEnabled = true)).third.opensOnSignUp)
    }

    @Test
    fun `startAuthorizationWith - Refuse create beside none, without opening on the sign-up page`() = runTest {
        val (errorSlot, requestErrorSlot, started) = startWithPrompt("none create")

        assertEquals("authorize.prompt.none_with_other_values", errorSlot.captured?.detailsId)
        assertEquals(OAuth2ErrorCode.INVALID_REQUEST, requestErrorSlot.captured)
        assertFalse(started.opensOnSignUp)
    }

    @Test
    fun `startAuthorizationWith - Do not open a refused request on the sign-up page`() = runTest {
        assertFalse(startWithPrompt("create", codeChallenge = null).third.opensOnSignUp)
    }

    @Test
    fun `pageToOpenOn - Answer the sign-up page in place of a sign-in letting the end-user sign up`() {
        assertEquals(
            InteractiveFlowStepPage.SignUp,
            startedAuthorization(opensOnSignUp = true).pageToOpenOn(SIGN_IN_ANY_ACCOUNT)
        )
    }

    @Test
    fun `pageToOpenOn - Answer a sign-in not letting the end-user sign up`() {
        val signIn = SIGN_IN_ANY_ACCOUNT.copy(signUpAllowed = false)

        assertEquals(signIn, startedAuthorization(opensOnSignUp = true).pageToOpenOn(signIn))
    }

    @Test
    fun `pageToOpenOn - Answer a page other than the sign-in`() {
        assertEquals(
            InteractiveFlowStepPage.Error,
            startedAuthorization(opensOnSignUp = true).pageToOpenOn(InteractiveFlowStepPage.Error)
        )
    }

    @Test
    fun `pageToOpenOn - Answer the sign-in where the request does not open on the sign-up page`() {
        assertEquals(
            SIGN_IN_ANY_ACCOUNT,
            startedAuthorization(opensOnSignUp = false).pageToOpenOn(SIGN_IN_ANY_ACCOUNT)
        )
    }

    private fun startedAuthorization(opensOnSignUp: Boolean) =
        OAuth2AuthorizeInteractiveFlowTypeManager.StartedAuthorization(
            session = mockk(),
            flow = mockk(),
            silent = false,
            opensOnSignUp = opensOnSignUp
        )

    private fun clientOfAudience(signUpEnabled: Boolean): Client {
        val audience = Audience(
            id = "test-audience",
            tokenAudience = "test-audience",
            signUpEnabled = signUpEnabled,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
        return mockk {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
            every { this@mockk.audience } returns audience
        }
    }

    private val maxAgeSlot = slot<Duration?>()
    private val loginPromptedSlot = slot<Boolean>()
    private val selectAccountPromptedSlot = slot<Boolean>()

    /**
     * Start an authorization for a valid client, carrying [prompt], and capture the refusal and the OAuth2 error
     * it is started with, beside what the start answered.
     */
    private suspend fun startWithPrompt(
        prompt: String,
        codeChallenge: String? = "challenge",
        maxAge: String? = null,
        scopeRefusal: BusinessException? = null,
        client: Client = mockk {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
    ): Triple<
        CapturingSlot<BusinessException?>,
        CapturingSlot<OAuth2ErrorCode?>,
        OAuth2AuthorizeInteractiveFlowTypeManager.StartedAuthorization
    > {
        setupDefaultFlow()
        setupValidClient(client, scopeRefusal = scopeRefusal)
        val errorSlot = slot<BusinessException?>()
        val requestErrorSlot = slot<OAuth2ErrorCode?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = any(),
                flow = any(),
                scopes = any(),
                requestedClaims = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                consentPrompted = any(),
                maxAge = captureNullable(maxAgeSlot),
                loginPrompted = capture(loginPromptedSlot),
                selectAccountPrompted = capture(selectAccountPromptedSlot),
                uiLocales = any(),
                error = captureNullable(errorSlot),
                requestError = captureNullable(requestErrorSlot)
            )
        } returns mockk()

        val started = manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = null,
                codeChallenge = codeChallenge,
                codeChallengeMethod = null,
                invitationToken = null,
                maxAge = maxAge,
                claims = null,
                uiLocales = null,
                prompt = prompt,
                requestObject = null,
                requestObjectUri = null
            )
        )
        return Triple(errorSlot, requestErrorSlot, started)
    }

    @Test
    fun `startAuthorizationWith - Pass nonce to startOAuth2Session`() = runTest {
        val client = mockk<Client> {
            every { authorizationFlow } returns null
            every { supportsGrantType(any()) } returns true
        }
        setupDefaultFlow()
        setupValidClient(client)
        val nonceSlot = slot<String?>()
        coEvery {
            manager.startOAuth2Session(
                client = any(),
                clientState = any(),
                clientNonce = captureNullable(nonceSlot),
                flow = any(),
                scopes = any(),
                redirectUri = any(),
                codeChallenge = any(),
                codeChallengeMethod = any(),
                invitationId = any(),
                error = any(),
                requestError = any()
            )
        } returns mockk()

        manager.startAuthorizationWith(
            UncheckedAuthorizationRequest(
                clientId = "client",
                redirectUri = "https://example.com/callback",
                scopes = null,
                state = null,
                nonce = "my-nonce-value",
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

        assertEquals("my-nonce-value", nonceSlot.captured)
    }

    @Test
    fun `startOAuth2Session - Start with the sign-in, the consent, the claims and their validation`() = runTest {
        val steps = stubNewSession()

        manager.startOAuth2Session()

        assertEquals(
            listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CONSENT,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            ),
            steps.captured
        )
    }

    @Test
    fun `startOAuth2Session - Start with the sign-up where an invitation brought the end-user`() = runTest {
        val steps = stubNewSession()

        manager.startOAuth2Session(invitationId = UUID.randomUUID())

        assertEquals(
            listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.CONSENT,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            ),
            steps.captured
        )
    }

    @Test
    fun `setAuthenticationDate - Write the moment the credential was proven, as it was seen`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        val passwordId = UUID.randomUUID()
        val written = slot<LocalDateTime>()
        val seen = slot<LocalDateTime>()
        coEvery {
            oauth2Repository.updateAuthenticationDate(sessionId, capture(written), capture(seen), passwordId, null)
        } returns 1

        val before = LocalDateTime.now()
        manager.setAuthenticationDate(session, passwordId)

        assertTrue(written.isCaptured)
        assertFalse(written.captured.isBefore(before.minus(TOLERANCE)))
        assertFalse(written.captured.isAfter(LocalDateTime.now().plus(TOLERANCE)))
        assertEquals(written.captured, seen.captured)
    }

    @Test
    fun `setAuthenticationDate - Write the moment a provider states the credential was proven`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        val provenAt = LocalDateTime.now().minusDays(3)
        val seen = slot<LocalDateTime>()
        coEvery {
            oauth2Repository.updateAuthenticationDate(sessionId, provenAt, capture(seen), null, null)
        } returns 1

        manager.setAuthenticationDate(session, passwordId = null, authenticationDate = provenAt)

        assertFalse(seen.captured.isBefore(LocalDateTime.now().minus(TOLERANCE)))
    }

    @Test
    fun `setAuthenticationDate - Write now in place of a moment a provider states in the future`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        val written = slot<LocalDateTime>()
        coEvery {
            oauth2Repository.updateAuthenticationDate(sessionId, capture(written), any(), null, null)
        } returns 1

        manager.setAuthenticationDate(
            session,
            passwordId = null,
            authenticationDate = LocalDateTime.now().plusMinutes(5)
        )

        assertFalse(written.captured.isAfter(LocalDateTime.now().plus(TOLERANCE)))
    }

    @Test
    fun `fetchServedOAuth2OrNull - Answer null for a session of another type, reading nothing`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { flowType } returns InteractiveFlowType.LINK_PROVIDER
        }

        assertNull(manager.fetchServedOAuth2OrNull(session))
        coVerify(exactly = 0) { oauth2Repository.findBySessionId(any()) }
    }

    @Test
    fun `fetchServedOAuth2OrNull - Refuse an authorization whose record is missing`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.findBySessionId(sessionId) } returns null

        val exception = assertThrows<BusinessException> { manager.fetchServedOAuth2OrNull(session) }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    @Test
    fun `setAuthenticationDate - Refuse a write that moved no row`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updateAuthenticationDate(sessionId, any(), any(), null, null) } returns 0

        val exception = assertThrows<BusinessException> { manager.setAuthenticationDate(session, null) }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    @Test
    fun `setAuthenticationDate - Refuse a session serving no authorization`() = runTest {
        // The id is left unstubbed: a session serving no authorization must be refused before anything
        // reaches for its record.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { flowType } returns InteractiveFlowType.LINK_PROVIDER
        }

        val exception = assertThrows<BusinessException> { manager.setAuthenticationDate(session, null) }

        assertEquals("auth.interactive_flow_session.oauth2.wrong_type", exception.detailsId)
        coVerify(exactly = 0) { oauth2Repository.updateAuthenticationDate(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `setPasswordId - Write the password the proven credential turned out to be`() = runTest {
        val sessionId = UUID.randomUUID()
        val passwordId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updatePasswordId(sessionId, passwordId) } returns 1

        manager.setPasswordId(session, passwordId)

        coVerify { oauth2Repository.updatePasswordId(sessionId, passwordId) }
    }

    @Test
    fun `setPasswordId - Refuse a write that moved no row`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        coEvery { oauth2Repository.updatePasswordId(sessionId, any()) } returns 0

        val exception = assertThrows<BusinessException> { manager.setPasswordId(session, UUID.randomUUID()) }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    @Test
    fun `setConsentedBy - Write when and how the scopes were consented, and return the record holding both`() =
        runTest {
            val sessionId = UUID.randomUUID()
            val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
            val oauth2 = oauth2With(consentedScopes = listOf("email"))
            val written = slot<LocalDateTime>()
            coEvery { oauth2Repository.updateConsentedAt(sessionId, capture(written), "USER") } returns 1

            val result = manager.setConsentedBy(session, oauth2, ConsentedBy.USER)

            assertEquals(oauth2.copy(consentedAt = written.captured, consentedBy = ConsentedBy.USER), result)
        }

    @Test
    fun `setConsentedBy - Refuse a write that moved no row`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        coEvery { oauth2Repository.updateConsentedAt(sessionId, any(), "AUTO") } returns 0

        val exception = assertThrows<BusinessException> {
            manager.setConsentedBy(session, oauth2With(), ConsentedBy.AUTO)
        }

        assertEquals("auth.interactive_flow_session.oauth2.missing", exception.detailsId)
    }

    /**
     * Stub starting the session and writing its record, and capture the steps the session is started with.
     */
    private fun stubNewSession(): CapturingSlot<List<InteractiveFlowStep>> {
        val steps = slot<List<InteractiveFlowStep>>()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns UUID.randomUUID()
        }
        coEvery {
            sessionManager.newSession(
                InteractiveFlowType.OAUTH2_AUTHORIZE, capture(steps), any(), any(), any(), any(), any()
            )
        } returns session
        coEvery { oauth2Repository.save(any<InteractiveFlowSessionTypeOAuth2AuthorizeEntity>()) } answers { firstArg() }
        return steps
    }

    private fun oauth2AndClient(
        clientId: String = "test-client",
        invitationId: UUID? = null,
        signUpEnabled: Boolean = true,
        invitationEnabled: Boolean = false
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val audience = Audience(
            id = "test-audience",
            tokenAudience = "test-audience",
            signUpEnabled = signUpEnabled,
            invitationEnabled = invitationEnabled,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
        val client = mockk<Client> {
            every { this@mockk.audience } returns audience
        }
        coEvery { clientManager.findClientById(clientId) } returns client
        if (invitationId != null) {
            every {
                invitationManager.getInvitationDisabledOrNull(audience, recoverable = false)
            } returns invitationDisabled.takeUnless { invitationEnabled }
        }
        return oauth2With(clientId = clientId, invitationId = invitationId)
    }

    @Test
    fun `getInvitationRefusalOrNull - Answer nothing for a request no invitation is bound to`() = runTest {
        val oauth2 = oauth2With(invitationId = null)

        assertNull(manager.getInvitationRefusalOrNull(mockk(), oauth2))
        verify(exactly = 0) { invitationManager.getInvitationDisabledOrNull(any(), any()) }
    }

    @Test
    fun `getInvitationRefusalOrNull - Answer nothing for an invitation its audience enables`() = runTest {
        val oauth2 = oauth2AndClient(invitationId = UUID.randomUUID(), invitationEnabled = true)

        assertNull(manager.getInvitationRefusalOrNull(session(userId = null), oauth2))
    }

    @Test
    fun `getInvitationRefusalOrNull - Refuse for good an invitation its audience no longer enables`() = runTest {
        val oauth2 = oauth2AndClient(invitationId = UUID.randomUUID(), invitationEnabled = false)

        assertSame(invitationDisabled, manager.getInvitationRefusalOrNull(session(userId = null), oauth2))
    }

    @Test
    fun `getInvitationRefusalOrNull - Answer nothing on a session that signed in to an existing account`() =
        runTest {
            val oauth2 = oauth2With(invitationId = UUID.randomUUID())

            assertNull(manager.getInvitationRefusalOrNull(session(userId = UUID.randomUUID()), oauth2))
            verify(exactly = 0) { invitationManager.getInvitationDisabledOrNull(any(), any()) }
        }

    @Test
    fun `checkInvitationEnabled - Throw the refusal of the invitation`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = oauth2With(invitationId = UUID.randomUUID())
        coEvery { manager.getInvitationRefusalOrNull(session, oauth2) } returns invitationDisabled

        val exception = assertThrows<BusinessException> { manager.checkInvitationEnabled(session, oauth2) }

        assertSame(invitationDisabled, exception)
    }

    @Test
    fun `checkInvitationEnabled - Pass an invitation that is not refused`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val oauth2 = oauth2With(invitationId = UUID.randomUUID())
        coEvery { manager.getInvitationRefusalOrNull(session, oauth2) } returns null

        manager.checkInvitationEnabled(session, oauth2)
    }

    @Test
    fun `checkSignUpAllowed - Succeed when sign-up is enabled`() = runTest {
        val oauth2 = oauth2AndClient(signUpEnabled = true, invitationEnabled = false)
        manager.checkSignUpAllowed(oauth2, recoverable = true)
    }

    @Test
    fun `checkSignUpAllowed - Succeed when both sign-up and invitation enabled without invitation`() = runTest {
        val oauth2 = oauth2AndClient(invitationId = null, signUpEnabled = true, invitationEnabled = true)
        manager.checkSignUpAllowed(oauth2, recoverable = true)
    }

    @Test
    fun `checkSignUpAllowed - Succeed when invitation required and invitation is bound`() = runTest {
        val oauth2 = oauth2AndClient(
            invitationId = UUID.randomUUID(),
            signUpEnabled = false,
            invitationEnabled = true
        )
        manager.checkSignUpAllowed(oauth2, recoverable = false)
    }

    @Test
    fun `checkSignUpAllowed - Throw when both sign-up and invitation are disabled`() = runTest {
        val oauth2 = oauth2AndClient(signUpEnabled = false, invitationEnabled = false)

        val exception = assertThrows<BusinessException> {
            manager.checkSignUpAllowed(oauth2, recoverable = true)
        }
        assertEquals("flow.sign_up.disabled", exception.detailsId)
    }

    @Test
    fun `checkSignUpAllowed - Throw when invitation required but not bound`() = runTest {
        val oauth2 = oauth2AndClient(invitationId = null, signUpEnabled = false, invitationEnabled = true)

        val exception = assertThrows<BusinessException> {
            manager.checkSignUpAllowed(oauth2, recoverable = false)
        }
        assertEquals("flow.sign_up.invitation_required", exception.detailsId)
    }

    @Test
    fun `checkSignUpAllowed - Refuse an invitation its audience no longer enables, though anybody may sign up`() =
        runTest {
            val oauth2 = oauth2AndClient(
                invitationId = UUID.randomUUID(),
                signUpEnabled = true,
                invitationEnabled = false
            )

            val exception = assertThrows<BusinessException> {
                manager.checkSignUpAllowed(oauth2, recoverable = true)
            }
            assertSame(invitationDisabled, exception)
        }

    @Test
    fun `checkSignUpAllowed - Refuse an invitation its audience no longer enables, where nobody may sign up`() =
        runTest {
            val oauth2 = oauth2AndClient(
                invitationId = UUID.randomUUID(),
                signUpEnabled = false,
                invitationEnabled = false
            )

            val exception = assertThrows<BusinessException> {
                manager.checkSignUpAllowed(oauth2, recoverable = true)
            }
            assertSame(invitationDisabled, exception)
        }

    @Test
    fun `checkSignUpAllowed - Respect recoverable flag`() = runTest {
        val oauth2 = oauth2AndClient(signUpEnabled = false, invitationEnabled = false)

        val recoverableException = assertThrows<BusinessException> {
            manager.checkSignUpAllowed(oauth2, recoverable = true)
        }
        assertTrue(recoverableException.recoverable)

        val nonRecoverableException = assertThrows<BusinessException> {
            manager.checkSignUpAllowed(oauth2, recoverable = false)
        }
        assertFalse(nonRecoverableException.recoverable)
    }

    @Test
    fun `checkSignUpAllowed - Refuse with a 400 the session is failed with`() = runTest {
        val disabled = oauth2AndClient(signUpEnabled = false, invitationEnabled = false)
        val invitationRequired = oauth2AndClient(invitationId = null, signUpEnabled = false, invitationEnabled = true)

        listOf(disabled, invitationRequired).forEach { oauth2 ->
            val exception = assertThrows<BusinessException> {
                manager.checkSignUpAllowed(oauth2, recoverable = false)
            }
            assertEquals(HttpStatus.BAD_REQUEST, exception.recommendedStatus)
        }
    }

    @Test
    fun `isSignUpOffered - Offer the sign-up page where signing up with a password is enabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = true)
        every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")
        every { uncheckedAuthConfig.passwordEnabled } returns true

        assertTrue(manager.isSignUpOffered(session, defaultFlow))
    }

    @Test
    fun `isSignUpOffered - Offer the sign-up page where only a provider is enabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = true)
        every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")
        every { uncheckedAuthConfig.passwordEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns listOf(mockk<EnabledProvider>())

        assertTrue(manager.isSignUpOffered(session, defaultFlow))
    }

    @Test
    fun `isSignUpOffered - Offer no sign-up page where neither a password nor a provider is enabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = true)
        every { defaultFlow.signUpUri } returns URI("https://auth.example.com/sign-up")
        every { uncheckedAuthConfig.passwordEnabled } returns false
        coEvery { providerManager.listEnabledProviders() } returns emptyList()

        assertFalse(manager.isSignUpOffered(session, defaultFlow))
    }

    @Test
    fun `isSignUpOffered - Offer no sign-up page where the flow declares none`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = true)
        every { defaultFlow.signUpUri } returns null

        assertFalse(manager.isSignUpOffered(session, defaultFlow))
    }

    @Test
    fun `isSignUpOffered - Offer no sign-up page where the end-user may not sign up`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = false)

        assertFalse(manager.isSignUpOffered(session, defaultFlow))
    }

    @Test
    fun `isSignUpOffered - Offer no sign-up page where the invitation of the session is refused`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        signUpAllowedFor(session, allowed = true, invitationRefusal = invitationDisabled)

        assertFalse(manager.isSignUpOffered(session, defaultFlow))
    }

    /**
     * Stubs the authorization of [session] as one [allowed] to sign up and, where it is, its invitation as
     * [invitationRefusal] answers it.
     */
    private fun signUpAllowedFor(
        session: OnGoingInteractiveFlowSession,
        allowed: Boolean,
        invitationRefusal: BusinessException? = null
    ) {
        val oauth2 = oauth2With()
        coEvery { manager.fetchOAuth2(session) } returns oauth2
        coEvery { manager.isSignUpAllowed(oauth2) } returns allowed
        if (allowed) coEvery { manager.getInvitationRefusalOrNull(session, oauth2) } returns invitationRefusal
    }

    private fun oauth2With(
        clientId: String = "test-client",
        consentedScopes: List<String>? = null,
        invitationId: UUID? = null
    ): InteractiveFlowSessionTypeOAuth2Authorize = InteractiveFlowSessionTypeOAuth2Authorize(
        sessionId = UUID.randomUUID(),
        clientId = clientId,
        redirectUri = "https://example.com/callback",
        requestedScopes = emptyList(),
        consentedScopes = consentedScopes,
        invitationId = invitationId
    )

    private fun claimOf(claimId: String) = mockk<EnabledClaim> { every { id } returns claimId }

    /** An authorization started with an invitation locking [lockedEmail] and proposing [proposedClaims]. */
    private fun invitedLockingEmail(
        session: OnGoingInteractiveFlowSession,
        lockedEmail: LockedClaim,
        proposedClaims: List<ProposedClaim> = emptyList()
    ) {
        val oauth2 = invited(lockedClaims = listOf(lockedEmail), proposedClaims = proposedClaims)
        coEvery { manager.fetchOAuth2(session) } returns oauth2
    }

    /**
     * The OAuth2 record of an authorization started with an invitation locking [lockedClaims] and proposing
     * [proposedClaims].
     */
    private fun invited(
        lockedClaims: List<LockedClaim>,
        proposedClaims: List<ProposedClaim> = emptyList()
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val invitationId = UUID.randomUUID()
        val invitation = mockk<Invitation>()
        coEvery { invitationManager.findById(invitationId) } returns invitation
        every { invitationManager.getLockedClaims(invitation) } returns lockedClaims
        every { invitationManager.getProposedClaims(invitation) } returns proposedClaims
        return mockk { every { this@mockk.invitationId } returns invitationId }
    }

    /** A session holding the account [userId], or none; whether it signed that account up is read only then. */
    private fun session(userId: UUID?, signedUp: Boolean = false) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.userId } returns userId
        if (userId != null) every { this@mockk.signedUp } returns signedUp
    }

    @Test
    fun `listLockedClaims - Lock the claims of the invitation while no account is on the session`() = runTest {
        val session = session(userId = null)
        val email = claimOf("email")
        val lockedEmail = LockedClaim(claim = email, value = "jane@enterprise.com")
        invitedLockingEmail(session, lockedEmail)

        assertEquals(listOf(lockedEmail), manager.listLockedClaims(session, listOf(email)))
    }

    @Test
    fun `listLockedClaims - Answer only the claims it is asked about`() = runTest {
        val session = session(userId = null)
        val email = claimOf("email")
        val lockedEmail = LockedClaim(claim = email, value = "jane@enterprise.com")
        invitedLockingEmail(session, lockedEmail)
        val givenName = claimOf("given_name")

        assertEquals(emptyList<LockedClaim>(), manager.listLockedClaims(session, listOf(givenName)))
    }

    @Test
    fun `listLockedClaims - Lock a claim the account this session signed up holds the value of`() = runTest {
        val userId = UUID.randomUUID()
        val session = session(userId = userId, signedUp = true)
        val email = claimOf("email")
        val lockedEmail = LockedClaim(claim = email, value = "jane@enterprise.com")
        invitedLockingEmail(session, lockedEmail)
        val held = mockk<CollectedClaim> {
            every { claim } returns email
            every { value } returns "Jane@Enterprise.com"
        }
        coEvery { collectedClaimManager.findByUserIdAndClaims(userId, listOf(email)) } returns listOf(held)
        every { collectedClaimManager.areOneValue(email, "Jane@Enterprise.com", "jane@enterprise.com") } returns true

        assertEquals(listOf(lockedEmail), manager.listLockedClaims(session, listOf(email)))
    }

    @Test
    fun `listLockedClaims - Unlock a claim the account this session signed up holds another value of`() = runTest {
        val userId = UUID.randomUUID()
        val session = session(userId = userId, signedUp = true)
        val email = claimOf("email")
        val lockedEmail = LockedClaim(claim = email, value = "jane@enterprise.com")
        invitedLockingEmail(session, lockedEmail)
        val held = mockk<CollectedClaim> {
            every { claim } returns email
            every { value } returns "jane.doe@gmail.com"
        }
        coEvery { collectedClaimManager.findByUserIdAndClaims(userId, listOf(email)) } returns listOf(held)
        every { collectedClaimManager.areOneValue(email, "jane.doe@gmail.com", "jane@enterprise.com") } returns false

        assertEquals(emptyList<LockedClaim>(), manager.listLockedClaims(session, listOf(email)))
    }

    @Test
    fun `listLockedClaims - Lock nothing on a session that signed in to an existing account`() = runTest {
        val session = session(userId = UUID.randomUUID(), signedUp = false)
        coEvery { manager.fetchOAuth2(session) } returns mockk()

        assertEquals(emptyList<LockedClaim>(), manager.listLockedClaims(session, listOf(mockk())))
        coVerify(exactly = 0) { invitationManager.findById(any()) }
    }

    @Test
    fun `listLockedClaims - Lock nothing on a session started without an invitation`() = runTest {
        val session = session(userId = null)
        coEvery { manager.fetchOAuth2(session) } returns
            mockk<InteractiveFlowSessionTypeOAuth2Authorize> { every { invitationId } returns null }

        assertEquals(emptyList<LockedClaim>(), manager.listLockedClaims(session, listOf(mockk())))
    }

    @Test
    fun `listInvitationClaims - Propose the claims of the invitation to the account this session signed up`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = session(userId = userId, signedUp = true)
            val givenName = claimOf("given_name")
            val proposedGivenName = ProposedClaim(claim = givenName, value = "Jane")
            val oauth2 = invited(lockedClaims = emptyList(), proposedClaims = listOf(proposedGivenName))
            coEvery { collectedClaimManager.findByUserIdAndClaims(userId, listOf(givenName)) } returns emptyList()

            val invitationClaims = manager.listInvitationClaims(session, oauth2, listOf(givenName))

            assertEquals(SessionInvitationClaims(emptyList(), listOf(proposedGivenName)), invitationClaims)
        }

    @Test
    fun `listInvitationClaims - Stop proposing a claim the account holds a row for, even without a value`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = session(userId = userId, signedUp = true)
            val givenName = claimOf("given_name")
            val oauth2 = invited(lockedClaims = emptyList(), proposedClaims = listOf(ProposedClaim(givenName, "Jane")))
            val answered = mockk<CollectedClaim> { every { claim } returns givenName }
            coEvery { collectedClaimManager.findByUserIdAndClaims(userId, listOf(givenName)) } returns listOf(answered)

            val invitationClaims = manager.listInvitationClaims(session, oauth2, listOf(givenName))

            assertEquals(SessionInvitationClaims.NONE, invitationClaims)
        }

    @Test
    fun `listInvitationClaims - Answer only the claims it is asked about`() = runTest {
        val session = session(userId = UUID.randomUUID(), signedUp = true)
        val oauth2 = invited(
            lockedClaims = emptyList(),
            proposedClaims = listOf(ProposedClaim(claim = claimOf("given_name"), value = "Jane"))
        )

        val invitationClaims = manager.listInvitationClaims(session, oauth2, listOf(claimOf("family_name")))

        assertEquals(SessionInvitationClaims.NONE, invitationClaims)
        coVerify(exactly = 0) { collectedClaimManager.findByUserIdAndClaims(any(), any()) }
    }

    @Test
    fun `listInvitationClaims - Propose the claims of the invitation while no account is on the session`() =
        runTest {
            val session = session(userId = null)
            val email = claimOf("email")
            val phoneNumber = claimOf("phone_number")
            val lockedPhoneNumber = LockedClaim(claim = phoneNumber, value = "+33600000000")
            val proposedEmail = ProposedClaim(claim = email, value = "jane@enterprise.com")
            val oauth2 = invited(lockedClaims = listOf(lockedPhoneNumber), proposedClaims = listOf(proposedEmail))

            val invitationClaims = manager.listInvitationClaims(session, oauth2, listOf(email, phoneNumber))

            assertEquals(SessionInvitationClaims(listOf(lockedPhoneNumber), listOf(proposedEmail)), invitationClaims)
            coVerify(exactly = 0) { collectedClaimManager.findByUserIdAndClaims(any(), any()) }
        }

    @Test
    fun `listLockedClaims - Lock the claims of the invitation without asking whether it is refused`() = runTest {
        val session = session(userId = null)
        val email = claimOf("email")
        val lockedEmail = LockedClaim(claim = email, value = "jane@enterprise.com")
        invitedLockingEmail(session, lockedEmail)

        assertEquals(listOf(lockedEmail), manager.listLockedClaims(session, listOf(email)))
        coVerify(exactly = 0) { manager.getInvitationRefusalOrNull(any(), any()) }
    }

    @Test
    fun `listInvitationClaims - Answer nothing on a session that signed in to an existing account`() = runTest {
        val session = session(userId = UUID.randomUUID(), signedUp = false)

        assertEquals(SessionInvitationClaims.NONE, manager.listInvitationClaims(session, mockk(), listOf(mockk())))
        coVerify(exactly = 0) { invitationManager.findById(any()) }
    }

    @Test
    fun `listInvitationClaims - Answer nothing on a session started without an invitation`() = runTest {
        val session = session(userId = UUID.randomUUID(), signedUp = true)
        val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize> { every { invitationId } returns null }

        assertEquals(SessionInvitationClaims.NONE, manager.listInvitationClaims(session, oauth2, listOf(mockk())))
    }

    @Test
    fun `canInvitationReachAccount - Reach the account while none is on the session`() = runTest {
        assertTrue(manager.canInvitationReachAccount(session(userId = null)))
    }

    @Test
    fun `canInvitationReachAccount - Reach the account this session signed up`() = runTest {
        assertTrue(manager.canInvitationReachAccount(session(userId = UUID.randomUUID(), signedUp = true)))
    }

    @Test
    fun `canInvitationReachAccount - Leave an existing account the session signed in to`() = runTest {
        assertFalse(manager.canInvitationReachAccount(session(userId = UUID.randomUUID(), signedUp = false)))
    }

    @Test
    fun `fetchReadableOAuth2OrNull - Return the record of an authorization`() = runTest {
        val session = authorizationSessionWithId()
        val entity = mockk<InteractiveFlowSessionTypeOAuth2AuthorizeEntity>()
        val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()
        coEvery { oauth2Repository.findBySessionId(session.id) } returns entity
        every { oauth2Mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity) } returns oauth2

        assertSame(oauth2, manager.fetchReadableOAuth2OrNull(session))
    }

    @Test
    fun `fetchReadableOAuth2OrNull - Return null for an authorization carrying no record`() = runTest {
        val session = authorizationSessionWithId()
        coEvery { oauth2Repository.findBySessionId(session.id) } returns null

        assertNull(manager.fetchReadableOAuth2OrNull(session))
    }

    @Test
    fun `fetchReadableOAuth2OrNull - Return null where the record cannot be read back`() = runTest {
        val session = authorizationSessionWithId()
        val entity = mockk<InteractiveFlowSessionTypeOAuth2AuthorizeEntity>()
        coEvery { oauth2Repository.findBySessionId(session.id) } returns entity
        every { oauth2Mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity) } throws internalBusinessExceptionOf(
            "mapper.interactive_flow_session_type_oauth2_authorize.invalid_property",
            "property" to "clientId"
        )

        assertNull(manager.fetchReadableOAuth2OrNull(session))
    }

    @Test
    fun `fetchReadableOAuth2OrNull - Return null without reading a record for a session running another type`() =
        runTest {
            // oauth2Repository is left unstubbed: reaching the assertion proves the read was never made.
            val session = mockk<FailedInteractiveFlowSession> {
                every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
            }

            assertNull(manager.fetchReadableOAuth2OrNull(session))
        }

    private fun authorizationSessionWithId() = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns UUID.randomUUID()
        every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
    }

    private companion object {
        /**
         * The clock moves between the assertion's own reading and the manager's, and on a slow runner it
         * moves further than a millisecond.
         */
        val TOLERANCE: Duration = Duration.ofSeconds(5)
    }
}
