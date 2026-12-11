package com.sympauthy.business.receiver

import com.sympauthy.business.sharedsignals.SecurityEventType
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
    val backchannelLogout: ReceiverBackchannelLogout? = null,
    /**
     * How the [Callback.SHARED_SIGNALS] callback reaches this receiver, where it declares it.
     */
    val sharedSignals: ReceiverSharedSignals? = null
) {
    init {
        require(authorization != null || backchannelLogout != null || sharedSignals != null) {
            "Receiver $id declares no callback."
        }
    }

    /**
     * The callbacks this receiver receives, for every client referencing it. Never empty.
     */
    val callbacks: Set<Callback>
        get() = buildSet {
            if (authorization != null) add(Callback.AUTHORIZATION)
            if (backchannelLogout != null) add(Callback.BACKCHANNEL_LOGOUT)
            if (sharedSignals != null) add(Callback.SHARED_SIGNALS)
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
 * Where the Security Event Tokens of [Callback.SHARED_SIGNALS] are pushed, the `Authorization` header sent with each
 * push where one is declared, and the [events] the receiver is sent. A Security Event Token is signed with this
 * server's key, so the header only proves to the receiver that the push is one it agreed to take.
 */
data class ReceiverSharedSignals(
    val endpoint: URI,
    val authorizationHeader: String?,
    /**
     * The event types the receiver is sent, each one a client subscribes to. Never empty.
     */
    val events: Set<SecurityEventType>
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
    BACKCHANNEL_LOGOUT,

    /**
     * OpenID Shared Signals Framework 1.0: the Security Event Tokens of the client's stream, pushed as RFC 8935 has
     * it, delivered by the queue once the change they report has committed. A client's receivers declare it once.
     * See `docs/design/shared-signals.md`.
     */
    SHARED_SIGNALS
}
