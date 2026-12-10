package com.sympauthy.business.receiver

import java.net.URI

/**
 * A server of the deployment's that this server makes [Callback]s to, declared once and referenced by id from
 * every client whose callbacks it receives.
 *
 * It is one dependency whatever passes through it and whichever client a call is made for, with one condition and
 * one circuit breaker — see `docs/design/receivers.md`.
 *
 * It carries what each callback it declares is sent with, and only those: a callback it declares is one whose
 * value is present.
 */
data class Receiver(
    val id: String,
    /**
     * How the [Callback.AUTHORIZATION] callback reaches this receiver, where it declares it.
     */
    val authorization: ReceiverAuthorization? = null,
    /**
     * How the [Callback.BACKCHANNEL_LOGOUT] callback reaches this receiver, where it declares it.
     */
    val backchannelLogout: ReceiverBackchannelLogout? = null
) {
    init {
        require(authorization != null || backchannelLogout != null) { "Receiver $id declares no callback." }
    }

    /**
     * The callbacks this receiver receives, for every client referencing it. Never empty.
     */
    val callbacks: Set<Callback>
        get() = buildSet {
            if (authorization != null) add(Callback.AUTHORIZATION)
            if (backchannelLogout != null) add(Callback.BACKCHANNEL_LOGOUT)
        }

    fun receives(callback: Callback): Boolean = callback in callbacks

    /**
     * The queue destination of the callbacks delivered to this receiver once a change has committed, named as its
     * condition is, so that each receiver's backlog is capped and counted on its own.
     */
    val queueDestination: String
        get() = "$QUEUE_DESTINATION_PREFIX$id"

    companion object {
        /**
         * What the queue destination of every receiver opens with.
         */
        const val QUEUE_DESTINATION_PREFIX = "receiver:"

        /**
         * The id of the receiver whose [queueDestination] is [destination], or null where it is no receiver's.
         */
        fun idOfQueueDestinationOrNull(destination: String): String? =
            destination.takeIf { it.startsWith(QUEUE_DESTINATION_PREFIX) }?.removePrefix(QUEUE_DESTINATION_PREFIX)
    }
}

/**
 * Where the [Callback.AUTHORIZATION] callback is sent, and the HMAC-SHA256 key it is signed with, proving to the
 * receiver that the call comes from this server rather than from any one client.
 */
data class ReceiverAuthorization(
    val url: URI,
    val secret: String
)

/**
 * Where the logout tokens of [Callback.BACKCHANNEL_LOGOUT] are posted. A logout token is signed with this server's
 * key, so nothing of the receiver's own is needed to prove where it comes from.
 */
data class ReceiverBackchannelLogout(
    val uri: URI
)

/**
 * A call this server makes to a [Receiver] about a client.
 */
enum class Callback {
    /**
     * The authorization webhook: asked during an authorization which scopes to grant, and waited on.
     */
    AUTHORIZATION,

    /**
     * OpenID Connect Back-Channel Logout 1.0: a logout token posted whenever a grant carrying `openid` that the
     * client holds is revoked, delivered by the queue once the revocation has committed. See
     * `docs/design/grants.md`.
     */
    BACKCHANNEL_LOGOUT
}
