package com.sympauthy.client.backchannel

import com.sympauthy.client.receiver.ReceiverEventsClient
import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_FORM_URLENCODED
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.time.Duration
import java.util.concurrent.TimeoutException

/**
 * Posts the logout tokens of OpenID Connect Back-Channel Logout 1.0 to a receiver's endpoint, through
 * [ReceiverEventsClient].
 */
@Singleton
class BackchannelLogoutClient(
    @Inject private val receiverEventsClient: ReceiverEventsClient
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
        return receiverEventsClient.post(request, timeout)
    }

    private companion object {
        const val LOGOUT_TOKEN = "logout_token"
    }
}
