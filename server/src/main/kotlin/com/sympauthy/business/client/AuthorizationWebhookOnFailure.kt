package com.sympauthy.business.client

/**
 * What a client's authorization does when the receiver of its authorization webhook cannot answer: the call fails
 * (network error, timeout, non-2xx response), or the receiver's circuit breaker refuses to make it. It is the
 * client's own, since clients sharing a receiver may want different policies.
 */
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
