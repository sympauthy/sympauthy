package com.sympauthy.client.sharedsignals

import com.sympauthy.client.receiver.ReceiverEventsClient
import io.micronaut.http.HttpHeaders.ACCEPT
import io.micronaut.http.HttpHeaders.AUTHORIZATION
import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_JSON
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.time.Duration
import java.util.concurrent.TimeoutException

/**
 * Pushes the Security Event Tokens of a client's stream to a receiver's endpoint, as RFC 8935 has a transmitter push
 * them, through [ReceiverEventsClient].
 */
@Singleton
class SecurityEventClient(
    @Inject private val receiverEventsClient: ReceiverEventsClient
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
        return receiverEventsClient.post(request, timeout)
    }

    companion object {
        /**
         * The media type RFC 8417 §7.2 registers for a Security Event Token.
         */
        const val SECURITY_EVENT_TOKEN = "application/secevent+jwt"
    }
}
