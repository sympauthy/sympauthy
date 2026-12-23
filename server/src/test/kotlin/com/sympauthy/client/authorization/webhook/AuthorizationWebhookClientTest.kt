package com.sympauthy.client.authorization.webhook

import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.config.advanced.AuthorizationWebhookAdvancedConfig
import com.sympauthy.config.advanced.EnabledAdvancedConfig
import io.micronaut.http.client.HttpClient
import io.micronaut.serde.ObjectMapper
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class AuthorizationWebhookClientTest {

    private val request = AuthorizationWebhookRequest(
        userId = "user-1",
        clientId = "client-1",
        requestedScopes = listOf("scope1"),
        claims = emptyMap()
    )

    @Test
    fun `callWebhook - Return the granted scopes of a valid answer`() = withWebhook { server, client, authorization ->
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"scopes":{"scope1":"grant"}}""")
        )

        val result = client.callWebhook(authorization, request)

        assertIs<AuthorizationWebhookResult.Success>(result)
        assertEquals(mapOf("scope1" to "grant"), result.response.scopes)

        val recordedRequest = server.takeRequest()
        assertEquals("POST", recordedRequest.method)
        assertTrue(
            recordedRequest.getHeader(AuthorizationWebhookClient.SIGNATURE_HEADER)!!
                .startsWith(AuthorizationWebhookClient.SIGNATURE_PREFIX)
        )
        assertEquals("application/json", recordedRequest.getHeader("Content-Type"))

        val body = recordedRequest.body.readUtf8()
        assertTrue(body.contains("\"user_id\""))
        assertTrue(body.contains("\"client_id\""))
        assertTrue(body.contains("\"requested_scopes\""))
    }

    @Test
    fun `callWebhook - Return a failure when no answer comes within the timeout`() =
        withWebhook(timeout = Duration.ofMillis(100)) { server, client, authorization ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"scopes":{"scope1":"grant"}}""")
                    .setBodyDelay(5, TimeUnit.SECONDS)
            )

            assertIs<AuthorizationWebhookResult.Failure>(client.callWebhook(authorization, request))
        }

    @Test
    fun `callWebhook - Return a failure on a client error`() = withWebhook { server, client, authorization ->
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"bad request"}""")
        )

        assertIs<AuthorizationWebhookResult.Failure>(client.callWebhook(authorization, request))
    }

    @Test
    fun `callWebhook - Return a failure on an invalid payload`() = withWebhook { server, client, authorization ->
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""not valid json""")
        )

        assertIs<AuthorizationWebhookResult.Failure>(client.callWebhook(authorization, request))
    }

    @Test
    fun `computeHmacSha256 - Produce the signature of a known input`() {
        val client = AuthorizationWebhookClient(mockk(), ObjectMapper.getDefault(), mockk())

        assertEquals(
            "8b5f48702995c1598c573db1e21866a9b825d4a794d169d7060a03605796360b",
            client.computeHmacSha256("secret", "message")
        )
    }

    /**
     * Runs [block] against a client posting to a webhook [MockWebServer] serves, waiting [timeout] for its answer,
     * and closes both once [block] ends.
     *
     * [block] runs off the test's virtual clock: the timeout under test is the one the client waits on a real
     * answer with, and on the virtual clock it would lapse the moment the test went idle waiting for one.
     */
    private fun withWebhook(
        timeout: Duration = Duration.ofSeconds(5),
        block: suspend (MockWebServer, AuthorizationWebhookClient, ReceiverAuthorization) -> Unit
    ) = runTest {
        val server = MockWebServer()
        val httpClient = HttpClient.create(server.url("/").toUrl())
        try {
            val advancedConfig = mockk<EnabledAdvancedConfig> {
                every { authorizationWebhook } returns AuthorizationWebhookAdvancedConfig(timeout = timeout)
            }
            val client = AuthorizationWebhookClient(httpClient, ObjectMapper.getDefault(), advancedConfig)
            val authorization = ReceiverAuthorization(
                url = URI.create(server.url("/webhook").toString()),
                secret = "test-secret"
            )
            withContext(Dispatchers.IO) { block(server, client, authorization) }
        } finally {
            httpClient.close()
            server.close()
        }
    }
}
