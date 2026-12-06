package com.sympauthy.client.authorization.webhook

import com.sympauthy.business.client.model.AuthorizationWebhook
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookRequest
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookResponse
import com.sympauthy.client.authorization.webhook.model.AuthorizationWebhookResult
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_JSON
import io.micronaut.http.client.HttpClient
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.time.withTimeout
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HTTP client responsible for calling the external authorization webhook endpoint.
 *
 * Serializes the [AuthorizationWebhookRequest] as JSON, signs the request body using HMAC-SHA256,
 * and sends it as a POST request with the signature in the `X-SympAuthy-Signature` header.
 *
 * The call is subject to a configurable timeout (`advanced.webhooks.authorization.timeout`).
 * All failures (network errors, timeouts, non-2xx responses, invalid payloads) are returned
 * as [AuthorizationWebhookResult.Failure] rather than thrown as exceptions. The cancellation of the coroutine
 * waiting on the answer is not a failure of the webhook, and is thrown.
 */
@Singleton
class AuthorizationWebhookClient(
    @Inject private val httpClient: HttpClient,
    @Inject private val objectMapper: ObjectMapper,
    @Inject private val advancedConfig: AdvancedConfig
) {

    /**
     * Post the user context and requested scopes [request] carries to the URL [authorizationWebhook] names,
     * signed with the secret it holds alongside that URL, and return the parsed answer as an
     * [AuthorizationWebhookResult.Success] — or, for any of the failures this class turns into a value rather
     * than an exception, an [AuthorizationWebhookResult.Failure] carrying what went wrong.
     */
    suspend fun callWebhook(
        authorizationWebhook: AuthorizationWebhook,
        request: AuthorizationWebhookRequest
    ): AuthorizationWebhookResult {
        val body = objectMapper.writeValueAsString(request)
        val signature = computeHmacSha256(authorizationWebhook.secret, body)
        val timeout = advancedConfig.orThrow().authorizationWebhook.timeout

        val httpRequest = HttpRequest
            .POST(authorizationWebhook.url, body)
            .contentType(APPLICATION_JSON)
            .accept(APPLICATION_JSON)
            .header(SIGNATURE_HEADER, "$SIGNATURE_PREFIX$signature")

        return try {
            val response = withTimeout(timeout) {
                httpClient.retrieve(httpRequest, AuthorizationWebhookResponse::class.java)
                    .awaitFirst()
            }
            AuthorizationWebhookResult.Success(response)
        } catch (e: TimeoutCancellationException) {
            AuthorizationWebhookResult.Failure(message = "No answer within $timeout", cause = e)
        } catch (cancelled: CancellationException) {
            // The request waiting on the answer was cancelled, which says nothing about the webhook.
            throw cancelled
        } catch (e: Exception) {
            AuthorizationWebhookResult.Failure(
                message = e.message ?: e::class.simpleName ?: "Unknown error",
                cause = e
            )
        }
    }

    internal fun computeHmacSha256(secret: String, body: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        val hash = mac.doFinal(body.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val HMAC_ALGORITHM = "HmacSHA256"
        internal const val SIGNATURE_HEADER = "X-SympAuthy-Signature"
        internal const val SIGNATURE_PREFIX = "sha256="
    }
}
