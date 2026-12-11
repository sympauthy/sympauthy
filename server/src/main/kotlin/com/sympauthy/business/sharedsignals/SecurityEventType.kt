package com.sympauthy.business.sharedsignals

import com.sympauthy.platform.wireName

/**
 * The types of the Security Event Tokens this server pushes to a client's stream, each named by the URI that
 * identifies it in a token's `events` and in a receiver's configuration. When each is sent, and to which clients, is
 * `docs/design/shared-signals.md`.
 */
enum class SecurityEventType(
    val uri: String,
    /**
     * Whether a receiver subscribes to it by listing it among its events. One that is not is sent only when a
     * client asks for it.
     */
    val subscribable: Boolean
) {
    /**
     * CAEP `session-revoked`: a grant carrying `openid` the client holds was revoked.
     */
    SESSION_REVOKED("https://schemas.openid.net/secevent/caep/event-type/session-revoked", true),

    /**
     * CAEP `credential-change`: a password was reset, or a second factor enrolled or removed.
     */
    CREDENTIAL_CHANGE("https://schemas.openid.net/secevent/caep/event-type/credential-change", true),

    /**
     * The verification event of OpenID Shared Signals Framework 1.0 §8.1.4, which a client asks for.
     */
    VERIFICATION("https://schemas.openid.net/secevent/ssf/event-type/verification", false);

    /**
     * The kind an event of this type is queued and counted under. An item a previous build queued under a kind no
     * type carries any more is read by none.
     */
    val kind: String
        get() = wireName

    companion object {
        /**
         * The types a receiver may subscribe to, in the order they are published.
         */
        val subscribableTypes: List<SecurityEventType>
            get() = entries.filter(SecurityEventType::subscribable)

        fun ofUriOrNull(uri: String): SecurityEventType? = entries.firstOrNull { it.uri == uri }

        fun ofKindOrNull(kind: String): SecurityEventType? = entries.firstOrNull { it.kind == kind }
    }
}
