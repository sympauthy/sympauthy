package com.sympauthy.business.token

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.api.exception.oauth2ExceptionOf
import com.sympauthy.business.claim.ClaimAclContext
import com.sympauthy.business.claim.ClaimAclManager
import com.sympauthy.business.claim.ClaimAclTokenDoors
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.jwt.DecodedJwt
import com.sympauthy.business.jwt.InvalidJwtException
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.business.jwt.JwtManager.Companion.REFRESH_KEY
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_GRANT
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.urls.EnabledUrlsConfig
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.LockMetrics
import com.sympauthy.platform.telemetry.TokenMetrics
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime.now
import java.util.*

@ExtendWith(MockKExtension::class)
class TokenRefreshManagerTest {

    @MockK
    lateinit var jwtManager: JwtManager

    @MockK
    lateinit var tokenManager: TokenManager

    private val userManager = mockk<UserManager>()

    /**
     * The real manager behind a spy rather than a mock: whether a grant is live, opened for the client
     * presenting it and opened for a finished account are functions of the grant, the client and the account
     * alone, so every scenario runs them instead of stubbing an answer to them.
     */
    @SpyK
    var grantManager = GrantManager(
        mockk(), mockk(), mockk(), userManager, mockk(),
        TokenMetrics(OpenTelemetry.noop()), mockk(), mockk(), mockk(), mockk()
    )

    @MockK
    lateinit var consentManager: ConsentManager

    /**
     * The real manager behind a spy rather than a mock: the binding rule a refresh asks it is a function of the
     * token alone, so every refresh scenario runs it instead of stubbing an answer to it.
     */
    @SpyK
    var dpopManager = DpopManager(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /** The real manager over the stripe table, so a test can say which row was taken before what. */
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @MockK
    lateinit var accessTokenGenerator: AccessTokenGenerator

    @MockK
    lateinit var refreshTokenGenerator: RefreshTokenGenerator

    @MockK
    lateinit var idTokenGenerator: IdTokenGenerator

    @MockK
    lateinit var claimAclManager: ClaimAclManager

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @SpyK
    @InjectMockKs
    lateinit var manager: TokenRefreshManager

    private fun mockRefreshableToken(clientId: String, userId: UUID?): AuthenticationToken {
        val grant = mockk<Grant> {
            every { this@mockk.clientId } returns clientId
            every { this@mockk.userId } returns userId
            every { audienceId } returns "test-audience"
            every { sessionId } returns null
            every { consentId } returns CONSENT_ID
        }
        return mockk {
            every { this@mockk.grant } returns grant
            every { dpopJkt } returns null
        }
    }

    private fun mockClient(clientId: String): Client {
        return mockk {
            every { id } returns clientId
            every { audience } returns mockk {
                every { id } returns "test-audience"
            }
        }
    }

    /** The doors every token of one response comes through. */
    private val doors = mockk<ClaimAclTokenDoors>()

    private val toldAccessToken = slot<Deferred<EncodedAuthenticationToken>>()

    /**
     * Stubs the doors of a token issued under [grant] to [client], bound where [dpopJkt] is set, as [doors]: a
     * generator handed any other set was handed doors the response did not build for it.
     */
    private fun stubDoors(grant: Grant, client: Client, dpopJkt: String?) {
        every { grant.consentedScopes } returns emptyList()
        every { grant.grantedScopes } returns emptyList()
        every { grant.clientScopes } returns emptyList()
        every { grant.authenticationDate } returns null
        val context = ClaimAclContext.of(grant, client, dpopJkt)
        every { claimAclManager.getTokenDoors(context, any()) } returns doors
    }

    @Test
    fun `refresh - Throw invalid_grant if the token does not verify`() = runTest {
        coEvery { jwtManager.decodeAndVerify(any(), any()) } throws InvalidJwtException("jwt.expired")

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(mockk(), TokenRequest.RefreshToken("test"))
        }

        assertEquals(INVALID_GRANT, exception.errorCode)
        assertEquals("jwt.expired", exception.detailsId)
    }

    @Test
    fun `refresh - Let a signing key failure through rather than blaming the grant`() = runTest {
        val keyFailure = BusinessException(
            recoverable = false,
            detailsId = "jwt.invalid_key",
            values = mapOf("name" to REFRESH_KEY),
            recommendedStatus = INTERNAL_SERVER_ERROR
        )
        coEvery { jwtManager.decodeAndVerify(any(), any()) } throws keyFailure

        val exception = assertThrows<BusinessException> {
            manager.refresh(mockk(), TokenRequest.RefreshToken("test"))
        }

        assertSame(keyFailure, exception)
        assertEquals(mapOf("name" to REFRESH_KEY), exception.values)
    }

    @Test
    fun `refresh - Throw throws if client id does not match`() = runTest {
        val client = mockk<Client>()
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val grant = mockk<Grant> {
            every { userId } returns UUID.randomUUID()
            every { clientId } returns "non-matching-client-id"
        }
        val refreshToken = mockk<AuthenticationToken> { every { this@mockk.grant } returns grant }

        every { client.id } returns "test-client"
        coEvery { jwtManager.decodeAndVerify(any(), any()) } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("test"))
        }

        assertEquals("token.mismatching_client", exception.detailsId)
    }

    @Test
    fun `refresh - Refuse a grant opened for another audience than its client now belongs to`() = runTest {
        val client = mockClient("test-client")
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val grant = mockk<Grant> {
            every { userId } returns UUID.randomUUID()
            every { clientId } returns "test-client"
            every { audienceId } returns "former-audience"
        }
        val refreshToken = mockk<AuthenticationToken> { every { this@mockk.grant } returns grant }

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("token"))
        }

        assertEquals(INVALID_GRANT, exception.errorCode)
        assertEquals("grant.mismatching_audience", exception.detailsId)
        assertEquals("description.grant.mismatching_audience", exception.descriptionId)
        assertEquals(
            mapOf(
                "grantAudienceId" to "former-audience",
                "clientId" to "test-client",
                "clientAudienceId" to "test-audience"
            ),
            exception.values
        )
        coVerify(exactly = 0) { accessTokenGenerator.generateAccessToken(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `refresh - Read the token again under the lock over its account`() = runTest {
        val userId = UUID.randomUUID()
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "$userId", keyId = null)
        val grant = mockk<Grant> { every { this@mockk.userId } returns userId }
        val refreshToken = mockk<AuthenticationToken> { every { this@mockk.grant } returns grant }
        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery {
            tokenManager.getAuthenticationToken(decodedToken)
        } returns refreshToken andThenThrows oauth2ExceptionOf(INVALID_GRANT, "grant.revoked")

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(mockk(), TokenRequest.RefreshToken("token"))
        }

        assertEquals("grant.revoked", exception.detailsId)
        coVerifyOrder {
            tokenManager.getAuthenticationToken(decodedToken)
            objectLockRepository.lock(LockKey.User(userId).stripe)
            tokenManager.getAuthenticationToken(decodedToken)
        }
    }

    @Test
    fun `refresh - Generate both tokens under the grant if refresh should be refreshed`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken> {
            every { issueDate } returns now()
        }
        val refreshedRefreshToken = mockk<EncodedAuthenticationToken>()

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { userManager.markRefreshed(userId, any()) } just runs
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns mockk()
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns true
        coEvery {
            refreshTokenGenerator.generateRefreshToken(grant, audience, GrantType.REFRESH_TOKEN, null)
        } returns refreshedRefreshToken
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns null

        val tokens = manager.refresh(client, TokenRequest.RefreshToken("token"))

        assertSame(accessToken, tokens.accessToken)
        assertSame(refreshedRefreshToken, tokens.refreshToken)
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Generate only access token`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken> {
            every { issueDate } returns now()
        }

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { userManager.markRefreshed(userId, any()) } just runs
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns mockk()
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns null

        val tokens = manager.refresh(client, TokenRequest.RefreshToken("token"))

        assertSame(accessToken, tokens.accessToken)
        assertNull(tokens.refreshToken)
        assertNull(tokens.idToken)
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Bind the new tokens to the key of the proof where the grant had none`() = runTest {
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", null)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken>()

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        stubDoors(grant, client, "jkt")
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, "jkt")
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns null

        val tokens = manager.refresh(client, TokenRequest.RefreshToken("token"), dpopJkt = "jkt")

        assertSame(accessToken, tokens.accessToken)
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Throw INVALID_GRANT when consent is revoked`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns null

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("token"))
        }
        assertEquals("grant.consent_revoked", exception.detailsId)
        coVerify(exactly = 0) { accessTokenGenerator.generateAccessToken(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `refresh - Refuse a grant of a person opened under no consent`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        every { grant.consentId } returns null

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("token"))
        }
        assertEquals("grant.consent_revoked", exception.detailsId)
        coVerify(exactly = 0) { consentManager.findActiveConsentByIdOrNull(any()) }
    }

    @Test
    fun `refresh - Move no last refresh where the refresh is refused`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns null

        assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("token"))
        }
        coVerify(exactly = 0) { userManager.markRefreshed(any(), any()) }
    }

    @Test
    fun `refresh - Skip consent check for client_credentials grants`() = runTest {
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", null)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken>()

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns null

        val tokens = manager.refresh(client, TokenRequest.RefreshToken("token"))

        assertSame(accessToken, tokens.accessToken)
        coVerify(exactly = 0) { consentManager.findActiveConsentByIdOrNull(any()) }
        coVerify(exactly = 0) { userManager.markRefreshed(any(), any()) }
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Move the person's last refresh to the moment the new access token was issued`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        val issueDate = now()
        val accessToken = mockk<EncodedAuthenticationToken> {
            every { this@mockk.issueDate } returns issueDate
        }

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns mockk()
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns null
        coEvery { userManager.markRefreshed(userId, issueDate) } just runs

        manager.refresh(client, TokenRequest.RefreshToken("token"))

        coVerify(exactly = 1) { userManager.markRefreshed(userId, issueDate) }
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Reissue the identity beside the access token`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken> {
            every { issueDate } returns now()
        }
        val idToken = mockk<EncodedAuthenticationToken>()

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { userManager.markRefreshed(userId, any()) } just runs
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns mockk()
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } returns accessToken
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns idToken

        val tokens = manager.refresh(client, TokenRequest.RefreshToken("token"))

        assertSame(idToken, tokens.idToken)
        assertSame(accessToken, toldAccessToken.captured.await())
    }

    @Test
    fun `refresh - Start the identity before the access token is issued`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val audience = client.audience
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)
        val grant = refreshToken.grant
        val accessToken = mockk<EncodedAuthenticationToken> {
            every { issueDate } returns now()
        }
        val accessTokenIssued = CompletableDeferred<Unit>()

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()
        coEvery { userManager.markRefreshed(userId, any()) } just runs
        coEvery { consentManager.findActiveConsentByIdOrNull(CONSENT_ID) } returns mockk()
        stubDoors(grant, client, null)
        coEvery {
            accessTokenGenerator.generateAccessToken(grant, audience, doors, GrantType.REFRESH_TOKEN, null)
        } coAnswers {
            accessTokenIssued.await()
            accessToken
        }
        every { manager.shouldRefreshToken(refreshToken, accessToken) } returns false
        coEvery {
            idTokenGenerator.generateIdToken(
                grant, match { it.id == "test-audience" }, capture(toldAccessToken), doors, GrantType.REFRESH_TOKEN
            )
        } returns mockk()

        val tokens = async { manager.refresh(client, TokenRequest.RefreshToken("token")) }
        runCurrent()

        assertFalse(tokens.isCompleted)
        assertFalse(toldAccessToken.captured.isCompleted)

        accessTokenIssued.complete(Unit)
        tokens.await()
    }

    @Test
    fun `shouldRefreshToken - Return false if refresh has no expiration`() {
        val refreshToken = mockk<AuthenticationToken>()
        every { refreshToken.expirationDate } returns null
        assertFalse(manager.shouldRefreshToken(refreshToken, mockk()))
    }

    @Test
    fun `shouldRefreshToken - Return true if refresh expiration is before access expiration`() {
        val refreshToken = mockk<AuthenticationToken>()
        val accessToken = mockk<EncodedAuthenticationToken>()

        every { refreshToken.expirationDate } returns now().minusDays(1)
        every { accessToken.expirationDate } returns now()

        assertTrue(manager.shouldRefreshToken(refreshToken, accessToken))
    }

    @Test
    fun `shouldRefreshToken - Return false if refresh expiration is after access expiration`() {
        val refreshToken = mockk<AuthenticationToken>()
        val accessToken = mockk<EncodedAuthenticationToken>()

        every { refreshToken.expirationDate } returns now()
        every { accessToken.expirationDate } returns now().minusDays(1)

        assertFalse(manager.shouldRefreshToken(refreshToken, accessToken))
    }

    @Test
    fun `refresh - Refuse an account no sign-up finished, and issue nothing`() = runTest {
        val userId = UUID.randomUUID()
        val client = mockClient("test-client")
        val decodedToken = DecodedJwt(id = UUID.randomUUID().toString(), subject = "sub", keyId = null)
        val refreshToken = mockRefreshableToken("test-client", userId)

        coEvery { jwtManager.decodeAndVerify(REFRESH_KEY, "token") } returns decodedToken
        coEvery { tokenManager.getAuthenticationToken(decodedToken) } returns refreshToken
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<OAuth2Exception> {
            manager.refresh(client, TokenRequest.RefreshToken("token"))
        }

        assertEquals(INVALID_GRANT, exception.errorCode)
        assertEquals("grant.invalid_user", exception.detailsId)
        coVerify(exactly = 0) { consentManager.findActiveConsentByIdOrNull(any()) }
        coVerify(exactly = 0) { accessTokenGenerator.generateAccessToken(any(), any(), any(), any(), any()) }
    }

    private companion object {
        val CONSENT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000901")
    }
}
