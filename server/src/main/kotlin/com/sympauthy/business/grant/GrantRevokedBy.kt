package com.sympauthy.business.grant

enum class GrantRevokedBy {
    /** The grant was revoked by its client via the RFC 7009 revocation endpoint. */
    CLIENT,

    /** The grant was revoked by an administrator via the admin API. */
    ADMIN,

    /** The grant was revoked as a consequence of the user's consent being revoked. */
    CONSENT_REVOKED,

    /**
     * The grant was revoked because the authorization code issued under it was presented again after it had
     * been exchanged, RFC 6749 §4.1.2.
     */
    AUTHORIZATION_CODE_REPLAYED,

    /**
     * The grant was opened by proving a password the person has since replaced through a password reset.
     */
    PASSWORD_RESET,

    /**
     * The grant was opened by proving a passkey an administrator has since removed from the person's account.
     */
    PASSKEY_REMOVED,

    /**
     * The grant was revoked by the person signing out of its client, which sent them to the logout endpoint with
     * an id token of the grant, OpenID Connect RP-Initiated Logout 1.0.
     */
    LOGOUT
}
