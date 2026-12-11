package com.sympauthy.client.sharedsignals

import com.sympauthy.client.backchannel.BackchannelLogoutClient.Companion.RECEIVER_EVENTS_CLIENT
import io.micronaut.http.HttpHeaders.ACCEPT
import io.micronaut.http.HttpHeaders.AUTHORIZATION
import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_JSON
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import jakarta.inject.Singleton
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.time.withTimeout
import java.net.URI
import java.time.Duration
import java.util.concurrent.TimeoutException

/**
 * Pushes the Security Event Tokens of a client's stream to a receiver's endpoint, as RFC 8935 has a transmitter push
 * them, through the client configured under `micronaut.http.services.receiver-events`, which follows no redirect.
 */
@Singleton
class SecurityEventClient(
    @param:Client(id = RECEIVER_EVENTS_CLIENT) private val httpClient: HttpClient
) {

    /**
     * Post [securityEventToken] to [uri] as RFC 8935 §2 has it, the token itself as the body, with
     * [authorizationHeader] as `Authorization` where there is one, and answer the status the endpoint answered with
     * where it is below `400`: a `2xx`, or a `3xx` that is not followed.
     *
     * Throws what the client throws for any other answer, the status it carries included, and a [TimeoutException]
     * where none came within [timeout].
     */
    suspend fun pushSecurityEvent(
        uri: URI,
        securityEventToken: String,
        authorizationHeader: String?,
        timeout: Duration
    ): Int {
        val request = HttpRequest.POST(uri, securityEventToken.toByteArray(Charsets.US_ASCII))
            .contentType(SECURITY_EVENT_TOKEN)
            .header(ACCEPT, APPLICATION_JSON)
            .apply { if (authorizationHeader != null) header(AUTHORIZATION, authorizationHeader) }
        return try {
            withTimeout(timeout) {
                httpClient.exchange(request).awaitFirst().code()
            }
        } catch (_: TimeoutCancellationException) {
            // Thrown as the failure it is rather than as the cancellation of the caller, which nothing cancelled.
            throw TimeoutException("No answer within $timeout")
        }
    }

    companion object {
        /**
         * The media type RFC 8417 §7.2 registers for a Security Event Token.
         */
        const val SECURITY_EVENT_TOKEN = "application/secevent+jwt"
    }
}
