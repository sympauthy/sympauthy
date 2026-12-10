package com.sympauthy.business.token

/**
 * A logout token queued for a receiver of the client [clientId], naming the person [subject] and the grant
 * [sessionId] the client knows as `sid`.
 *
 * It holds what was fixed when the grant was revoked, and nothing signed: each attempt signs a token of its own,
 * since the grant may be collected long before the last of them — see `docs/design/grants.md`.
 */
data class QueuedLogoutToken(
    val clientId: String,
    val subject: String,
    val sessionId: String
)
