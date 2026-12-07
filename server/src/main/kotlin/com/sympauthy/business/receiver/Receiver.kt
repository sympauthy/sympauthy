package com.sympauthy.business.receiver

import java.net.URI

/**
 * A server of the deployment's that this server makes [Callback]s to, declared once and referenced by id from
 * every client whose callbacks it receives.
 *
 * It is one dependency whatever passes through it and whichever client a call is made for, with one condition and
 * one circuit breaker — see `docs/design/receivers.md`.
 */
data class Receiver(
    val id: String,
    /**
     * Where the [Callback.AUTHORIZATION] callback is sent.
     */
    val url: URI,
    /**
     * The HMAC-SHA256 key the [Callback.AUTHORIZATION] callback is signed with, proving to the receiver that the
     * call comes from this server rather than from any one client.
     */
    val secret: String,
    /**
     * The callbacks this receiver receives, for every client referencing it. Never empty.
     */
    val callbacks: Set<Callback>,
) {
    fun receives(callback: Callback): Boolean = callback in callbacks
}

/**
 * A call this server makes to a [Receiver] about a client.
 */
enum class Callback {
    /**
     * The authorization webhook: asked during an authorization which scopes to grant, and waited on.
     */
    AUTHORIZATION
}
