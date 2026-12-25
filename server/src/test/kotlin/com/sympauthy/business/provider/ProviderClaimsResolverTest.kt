package com.sympauthy.business.provider

import com.jayway.jsonpath.JsonPath
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.provider.config.ProviderOAuth2Config
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.business.provider.config.ProviderUserInfoConfig
import com.sympauthy.business.provider.oauth2.ProviderOAuth2Tokens
import com.sympauthy.business.provider.openidconnect.ProviderIdTokenClaimsExtractor
import com.sympauthy.business.provider.openidconnect.ProviderIdTokenManager
import com.sympauthy.client.UserInfoEndpointClient
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.telemetry.Outcome
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.http.client.exceptions.ReadTimeoutException
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime

@ExtendWith(MockKExtension::class)
class ProviderClaimsResolverTest {

    @MockK
    lateinit var providerIdTokenManager: ProviderIdTokenManager

    @MockK
    lateinit var providerIdTokenClaimsExtractor: ProviderIdTokenClaimsExtractor

    @MockK
    lateinit var userInfoEndpointClient: UserInfoEndpointClient

    @MockK
    lateinit var remoteCallMonitor: RemoteCallMonitor

    @InjectMockKs
    lateinit var resolver: ProviderClaimsResolver

    private val provider = EnabledProvider(
        id = "test-provider",
        name = "Test Provider",
        userInfo = mockk<ProviderUserInfoConfig>(),
        auth = mockk<ProviderOAuth2Config>()
    )

    /** Tokens carrying no ID token, so the claims are read from the userinfo endpoint. */
    private val tokens = ProviderOAuth2Tokens(accessToken = "access-token", refreshToken = null)

    /** What the monitor's judge was handed, which is what the provider's condition and the metric count. */
    private val judgedFailures = mutableListOf<Throwable>()

    /** What the monitor's judge answered for each of [judgedFailures]. */
    private val judgedOutcomes = mutableListOf<Outcome>()

    private fun stubUserInfoEndpointFailing(failure: Exception) {
        coEvery {
            remoteCallMonitor.observe<Map<*, *>>(any(), any(), any(), any(), any())
        } coAnswers {
            try {
                arg<suspend () -> Map<*, *>>(4).invoke()
            } catch (e: Exception) {
                judgedOutcomes += arg<(Throwable) -> Outcome>(2).invoke(e)
                judgedFailures += e
                throw e
            }
        }
        coEvery { userInfoEndpointClient.fetchUserInfo(any(), any()) } throws failure
    }

    @Test
    fun `resolveAuthentication - Fail the session and degrade the provider where it refuses the access token`() =
        runTest {
            stubUserInfoEndpointFailing(
                HttpClientResponseException("Unauthorized", HttpResponse.status<Any>(HttpStatus.UNAUTHORIZED))
            )

            val failure = assertThrows<BusinessException> { resolver.resolveAuthentication(provider, tokens) }

            assertEquals("provider.user_info.failed", failure.detailsId)
            assertFalse(failure.recoverable)
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
            assertEquals("test-provider", failure.values["providerId"])
            assertEquals(Outcome.Error("401"), judgedOutcomes.single())
        }

    @Test
    fun `resolveAuthentication - Report an answer it cannot use to the provider's condition as an answer`() = runTest {
        stubUserInfoEndpointFailing(HttpClientResponseException("Empty body", HttpResponse.ok<Any>()))

        assertThrows<BusinessException> { resolver.resolveAuthentication(provider, tokens) }

        assertEquals(Outcome.Refused("200"), judgedOutcomes.single())
    }

    @Test
    fun `resolveAuthentication - Have the provider's failure judged as it was thrown, not as the flow reports it`() =
        runTest {
            val thrown = ReadTimeoutException.TIMEOUT_EXCEPTION
            stubUserInfoEndpointFailing(thrown)

            val failure = assertThrows<BusinessException> { resolver.resolveAuthentication(provider, tokens) }

            assertEquals("provider.user_info.failed", failure.detailsId)
            assertSame(thrown, judgedFailures.single())
            assertSame(thrown, failure.cause)
        }

    @Test
    fun `resolveAuthentication - Date the authentication by the auth_time of an id token it checked`() = runTest {
        val openIdConnectConfig = mockk<ProviderOpenIdConnectConfig>()
        val openIdConnectProvider = EnabledProvider(
            id = "test-provider",
            name = "Test Provider",
            userInfo = null,
            auth = openIdConnectConfig
        )
        val idTokenClaims = mapOf<String, Any?>("sub" to "subject", "auth_time" to 1_000L)
        val claims = RawProviderClaims(subject = "subject")
        val authenticationDate = LocalDateTime.of(2026, 12, 1, 10, 0)
        coEvery {
            providerIdTokenManager.validateAndExtractClaims(
                "test-provider", openIdConnectConfig, "id-token", "access-token", "nonce"
            )
        } returns idTokenClaims
        every { providerIdTokenClaimsExtractor.extractClaims("test-provider", idTokenClaims) } returns claims
        every {
            providerIdTokenClaimsExtractor.extractAuthenticationDateOrNull(idTokenClaims)
        } returns authenticationDate

        val authentication = resolver.resolveAuthentication(
            openIdConnectProvider,
            tokens.copy(idToken = "id-token"),
            "nonce"
        )

        assertEquals(ProviderAuthentication(claims, authenticationDate), authentication)
    }

    @Test
    fun `resolveAuthentication - Read an OAuth2 provider's user info and not the id token it answered with`() =
        runTest {
            val oauth2Provider = EnabledProvider(
                id = "test-provider",
                name = "Test Provider",
                userInfo = ProviderUserInfoConfig(
                    uri = URI("https://provider.example/user"),
                    paths = mapOf(ProviderUserInfoPathKey.SUB to JsonPath.compile("$.id"))
                ),
                auth = mockk<ProviderOAuth2Config>()
            )
            coEvery {
                remoteCallMonitor.observe<Map<*, *>>(any(), any(), any(), any(), any())
            } coAnswers { arg<suspend () -> Map<*, *>>(4).invoke() }
            coEvery {
                userInfoEndpointClient.fetchUserInfo(any(), any())
            } returns mapOf("id" to "user-info-id", "sub" to "id-token-sub")

            val authentication = resolver.resolveAuthentication(oauth2Provider, tokens.copy(idToken = "id-token"))

            assertEquals(ProviderAuthentication(RawProviderClaims(subject = "user-info-id"), null), authentication)
            verify(exactly = 0) { providerIdTokenClaimsExtractor.extractClaims(any(), any()) }
        }
}
