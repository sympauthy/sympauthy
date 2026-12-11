package com.sympauthy.client.receiver

import io.micronaut.http.HttpRequest
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import jakarta.inject.Singleton
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.time.withTimeout
import java.time.Duration
import java.util.concurrent.TimeoutException

/**
 * Posts the events a client receives at a receiver's endpoint — a logout token, a Security Event Token — through the
 * client configured under `micronaut.http.services.receiver-events`, which follows no redirect.
 */
@Singleton
class ReceiverEventsClient(
    @param:Client(id = RECEIVER_EVENTS_CLIENT) private val httpClient: HttpClient
) {

    /**
     * Send [request], and answer the status the endpoint answered with where it is below `400`: a `2xx`, or a `3xx`
     * that is not followed.
     *
     * Throws what the client throws for any other answer, the status it carries included, and a [TimeoutException]
     * where none came within [timeout].
     */
    suspend fun post(request: HttpRequest<*>, timeout: Duration): Int {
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
    }
}
