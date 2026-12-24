package com.sympauthy.business.provider.openidconnect

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.health.RemoteCallMonitor
import com.sympauthy.platform.telemetry.LibraryHttpCallTracer
import io.micronaut.core.async.propagation.KotlinCoroutinePropagation
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.sdk.trace.export.SpanExporter
import io.opentelemetry.semconv.ErrorAttributes.ERROR_TYPE
import io.opentelemetry.semconv.HttpAttributes.HTTP_RESPONSE_STATUS_CODE
import io.opentelemetry.semconv.UrlAttributes.URL_FULL
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.net.URI
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext

class ProviderIdTokenManagerTest {

    private val conditionMonitor = ConditionMonitor()

    private val manager = ProviderIdTokenManager(
        RemoteCallMonitor(conditionMonitor, OpenTelemetry.noop()),
        LibraryHttpCallTracer(OpenTelemetry.noop())
    )

    /**
     * The configuration of a provider whose key set is at [jwksUri].
     */
    private fun configWithKeySetAt(jwksUri: URI) = ProviderOpenIdConnectConfig(
        clientId = "client",
        clientSecret = "secret",
        scopes = emptyList(),
        issuer = URI("https://issuer.example.com"),
        authorizationUri = URI("https://issuer.example.com/authorize"),
        tokenUri = URI("https://issuer.example.com/token"),
        jwksUri = jwksUri
    )

    /**
     * An id token whose signature is never checked: the key set is fetched first.
     */
    private val idToken = Base64.getUrlEncoder().withoutPadding().let { encoder ->
        listOf("""{"alg":"RS256","kid":"key"}""", """{"sub":"someone"}""", "signature")
            .joinToString(".") { encoder.encodeToString(it.toByteArray()) }
    }

    @Test
    fun `validateAndExtractClaims - Report a key set that cannot be fetched to the provider's condition`() =
        runTest {
            // Nothing listens on port 1.
            val config = configWithKeySetAt(URI("http://127.0.0.1:1/jwks"))

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, idToken, accessToken, null)
            }

            assertTrue(conditionMonitor.isDegraded(Condition.Provider("example")))
            assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    /**
     * An id token signed with [signingKey], issued by [issuer] to [audience], and carrying [nonce] and
     * [authorizedParty] where one is given.
     */
    private fun signedIdToken(
        nonce: String? = null,
        issuer: String = "https://issuer.example.com",
        audience: List<String> = listOf("client"),
        authorizedParty: String? = null,
        atHash: Any? = null
    ): String {
        val now = Date()
        val claims = JWTClaimsSet.Builder()
            .subject("someone")
            .issuer(issuer)
            .audience(audience)
            .issueTime(now)
            .expirationTime(Date(now.time + 60_000))
            .apply { nonce?.let { claim("nonce", it) } }
            .apply { authorizedParty?.let { claim("azp", it) } }
            .apply { atHash?.let { claim("at_hash", it) } }
            .build()
        return SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID("key").build(), claims)
            .apply { sign(RSASSASigner(signingKey)) }
            .serialize()
    }

    /**
     * Run [block] against the configuration of a provider serving the public half of [signingKey] as its key set.
     */
    private fun withKeySet(block: suspend (ProviderOpenIdConnectConfig) -> Unit) = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(JWKSet(signingKey.toPublicJWK()).toString()))
        server.start()
        try {
            block(configWithKeySetAt(server.url("/jwks").toUri()))
        } finally {
            server.close()
        }
    }

    @Test
    fun `validateAndExtractClaims - Return the claims of a token carrying the nonce sent`() = withKeySet { config ->
        val claims = manager.validateAndExtractClaims("example", config, signedIdToken("nonce"), accessToken, "nonce")

        assertEquals("someone", claims["sub"])
    }

    @Test
    fun `validateAndExtractClaims - Refuse a token carrying another nonce as the caller's failure`() =
        withKeySet { config ->
            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, signedIdToken("another"), accessToken, "nonce")
            }

            assertEquals("provider.openid_connect.invalid_nonce", exception.detailsId)
            assertEquals("example", exception.values["providerId"])
            assertEquals(BAD_REQUEST, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Refuse a token carrying no nonce where one was sent`() = withKeySet { config ->
        val exception = assertThrows<BusinessException> {
            manager.validateAndExtractClaims("example", config, signedIdToken(), accessToken, "nonce")
        }

        assertEquals("provider.openid_connect.invalid_nonce", exception.detailsId)
        assertEquals(BAD_REQUEST, exception.recommendedStatus)
    }

    @Test
    fun `validateAndExtractClaims - Raise a token failing its check as internal before its nonce is compared`() =
        withKeySet { config ->
            val token = signedIdToken("another", issuer = "https://other.example.com")

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")
            }

            assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Raise a token naming another issuer as internal`() = withKeySet { config ->
        val token = signedIdToken("nonce", issuer = "https://other.example.com")

        val exception = assertThrows<BusinessException> {
            manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")
        }

        assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
        assertEquals("example", exception.values["providerId"])
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `validateAndExtractClaims - Raise a token naming another audience besides the client as internal`() =
        withKeySet { config ->
            val token = signedIdToken("nonce", audience = listOf("client", "another-party"))

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")
            }

            assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
            assertEquals("example", exception.values["providerId"])
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Return the claims of a token authorized to the client`() = withKeySet { config ->
        val token = signedIdToken("nonce", authorizedParty = "client")

        val claims = manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")

        assertEquals("someone", claims["sub"])
    }

    @Test
    fun `validateAndExtractClaims - Raise a token authorized to another party as internal`() =
        withKeySet { config ->
            val token = signedIdToken("nonce", authorizedParty = "another-party")

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")
            }

            assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
            assertEquals("example", exception.values["providerId"])
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Raise a token whose at_hash is not the access token's as internal`() =
        withKeySet { config ->
            val token = signedIdToken("nonce", atHash = atHash)

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, token, "another-access-token", "nonce")
            }

            assertEquals("provider.openid_connect.invalid_at_hash", exception.detailsId)
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Raise a token whose at_hash is not a string as an invalid token`() =
        withKeySet { config ->
            val token = signedIdToken("nonce", atHash = 42)

            val exception = assertThrows<BusinessException> {
                manager.validateAndExtractClaims("example", config, token, accessToken, "nonce")
            }

            assertEquals("provider.openid_connect.invalid_id_token", exception.detailsId)
            assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
        }

    @Test
    fun `validateAndExtractClaims - Trace the fetch of the key set under the request, with the status answered`() =
        runTest {
            val exported = CopyOnWriteArrayList<SpanData>()
            val tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(object : SpanExporter {
                    override fun export(spans: Collection<SpanData>): CompletableResultCode {
                        exported.addAll(spans)
                        return CompletableResultCode.ofSuccess()
                    }

                    override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()

                    override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
                }))
                .build()
            val sdk = OpenTelemetrySdk.builder().setTracerProvider(tracerProvider).build()
            val tracedManager = ProviderIdTokenManager(
                RemoteCallMonitor(ConditionMonitor(), OpenTelemetry.noop()),
                LibraryHttpCallTracer(sdk)
            )
            val server = MockWebServer()
            repeat(2) { server.enqueue(MockResponse().setResponseCode(503)) }
            server.start()
            val config = configWithKeySetAt(server.url("/jwks?tenant=a").toUri())
            val request = sdk.getTracer("test").spanBuilder("GET /callback").startSpan()
            val propagated = PropagatedContext.empty()
                .plus(OpenTelemetryPropagationContext(Context.root().with(request)))

            withContext(KotlinCoroutinePropagation.addPropagatedContext(EmptyCoroutineContext, propagated)) {
                assertThrows<BusinessException> {
                    tracedManager.validateAndExtractClaims("example", config, idToken, accessToken, null)
                }
            }
            request.end()
            server.close()
            tracerProvider.close()

            val fetch = exported.first { it.kind == SpanKind.CLIENT }
            assertEquals("GET", fetch.name)
            assertEquals(request.spanContext.spanId, fetch.parentSpanId)
            assertEquals(503L, fetch.attributes.get(HTTP_RESPONSE_STATUS_CODE))
            assertEquals("503", fetch.attributes.get(ERROR_TYPE))
            assertEquals(server.url("/jwks").toString() + "?REDACTED", fetch.attributes.get(URL_FULL))
            assertFalse(fetch.events.any { "tenant=a" in it.attributes.asMap().values.toString() })
        }

    /** OpenID Connect Core 1.0, appendix A.3. */
    private val accessToken = "jHkWEdUXMU1BwAsC4vtUsZwnNvTIxEl0z9K3vx5KF0Y"
    private val atHash = "77QmUPtjPfzWtF2AnpK9RQ"

    @Test
    fun `validateAtHash - Accept the hash of the access token from the same response`() {
        assertDoesNotThrow {
            manager.validateAtHash(atHash, accessToken, JWSAlgorithm.RS256, "provider")
        }
    }

    @Test
    fun `validateAtHash - Refuse the hash of another access token`() {
        val exception = assertThrows<BusinessException> {
            manager.validateAtHash(atHash, "another-access-token", JWSAlgorithm.RS256, "provider")
        }

        assertEquals("provider.openid_connect.invalid_at_hash", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `validateAtHash - Leave the claim unchecked under an algorithm naming no digest`() {
        assertDoesNotThrow {
            manager.validateAtHash(atHash, "another-access-token", JWSAlgorithm.parse("EdDSA"), "provider")
        }
    }

    private companion object {

        /**
         * The key the provider signs its id tokens with, generated once for the class.
         */
        val signingKey: RSAKey = RSAKeyGenerator(2048).keyID("key").generate()
    }
}
