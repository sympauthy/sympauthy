package com.sympauthy.business.client

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver

/**
 * A client's authorization webhook: the [Callback.AUTHORIZATION] callback of the one receiver of the client
 * declaring it, called to determine which scopes to grant or deny during the authorization flow, and what the
 * client's authorization does without its answer.
 */
data class AuthorizationWebhook(
    /**
     * The receiver the callback is sent to, which every client referencing it shares.
     */
    val receiver: Receiver,
    /**
     * The behavior to adopt when the webhook call fails (network error, timeout, non-2xx response), or the
     * receiver's circuit breaker refuses to make it. The client's own, since clients sharing a receiver may want
     * different policies.
     */
    val onFailure: AuthorizationWebhookOnFailure,
)

enum class AuthorizationWebhookOnFailure {
    /**
     * Deny all requested scopes if the webhook call fails.
     */
    DENY_ALL,

    /**
     * Fall back to the standard scope granting rules if the webhook call fails.
     */
    FALLBACK_TO_RULES
}
