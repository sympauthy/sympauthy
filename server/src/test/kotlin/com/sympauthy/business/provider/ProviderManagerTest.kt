package com.sympauthy.business.provider

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.client.openidconnect.OpenIdConnectDiscoveryClient
import com.sympauthy.config.provider.EnabledProvidersConfig
import com.sympauthy.config.provider.ProviderConfig
import com.sympauthy.config.provider.ProviderOpenIdConnectInputConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.health.RemoteCallMonitor
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.ConnectException
import java.net.URI

/**
 * Resolving a provider at startup, and telling a provider that cannot be reached apart from one that answers
 * with something it cannot be resolved from.
 */
@ExtendWith(MockKExtension::class)
class ProviderManagerTest {

    private val discoveryClient = mockk<OpenIdConnectDiscoveryClient>()

    private val conditionMonitor = ConditionMonitor()

    private val issuer = URI.create("https://accounts.example.com")

    private val manager = ProviderManager(
        providersConfig = EnabledProvidersConfig(
            listOf(
                ProviderConfig(
                    id = "example",
                    name = "Example",
                    auth = ProviderOpenIdConnectInputConfig(
                        clientId = "client",
                        clientSecret = "secret",
                        scopes = listOf("openid"),
                        issuer = issuer
                    ),
                    userInfo = null
                )
            )
        ),
        openIdConnectDiscoveryClient = discoveryClient,
        remoteCallMonitor = RemoteCallMonitor(conditionMonitor, OpenTelemetry.noop())
    )

    @AfterEach
    fun close() {
        manager.close()
    }

    @Test
    fun `init - Starts a provider that cannot be reached disabled and its condition degraded`() = runTest {
        coEvery { discoveryClient.fetchDiscovery(issuer) } throws ConnectException("Refused")

        manager.init()

        assertTrue(manager.listProviders().single() is DisabledProvider)
        assertTrue(conditionMonitor.isDegraded(Condition.Provider("example")))
    }

    @Test
    fun `init - Disables a provider answering with something unusable without degrading its condition`() =
        runTest {
            coEvery { discoveryClient.fetchDiscovery(issuer) } throws HttpClientResponseException(
                "Not Found",
                HttpResponse.notFound<Any>()
            )

            manager.init()

            assertTrue(manager.listProviders().single() is DisabledProvider)
            assertFalse(conditionMonitor.isDegraded(Condition.Provider("example")))
        }

    @Test
    fun `init - Disables a provider with an internal failure naming the issuer its discovery was fetched from`() =
        runTest {
            val refused = ConnectException("Refused")
            coEvery { discoveryClient.fetchDiscovery(issuer) } throws refused

            manager.init()

            val cause = (manager.listProviders().single() as DisabledProvider).cause
            assertTrue(cause is BusinessException)
            assertEquals(INTERNAL_SERVER_ERROR, cause.answeredStatus)
            assertEquals("provider.openid_connect.discovery_failed", cause.detailsId)
            assertEquals(mapOf("issuer" to issuer.toString()), cause.values)
            assertSame(refused, cause.cause)
        }
}
