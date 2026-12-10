package com.sympauthy.client.backchannel

import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_FORM_URLENCODED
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
 * Posts the logout tokens of OpenID Connect Back-Channel Logout 1.0 to a receiver's endpoint, through the client
 * configured under `micronaut.http.services.receiver-events`, which follows no redirect.
 */
@Singleton
class BackchannelLogoutClient(
    @param:Client(id = RECEIVER_EVENTS_CLIENT) private val httpClient: HttpClient
) {

    /**
     * Post [logoutToken] to [uri] as §2.5 has it, a form carrying it as `logout_token`, and answer the status the
     * endpoint answered with where it is below `400`: a `2xx`, or a `3xx` that is not followed.
     *
     * Throws what the client throws for any other answer, the status it carries included, and a [TimeoutException]
     * where none came within [timeout].
     */
    suspend fun postLogoutToken(uri: URI, logoutToken: String, timeout: Duration): Int {
        val request = HttpRequest.POST(uri, mapOf(LOGOUT_TOKEN to logoutToken))
            .contentType(APPLICATION_FORM_URLENCODED)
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
         * The HTTP client the events a client receives at a receiver's endpoint are sent through.
         */
        const val RECEIVER_EVENTS_CLIENT = "receiver-events"

        private const val LOGOUT_TOKEN = "logout_token"
    }
}
