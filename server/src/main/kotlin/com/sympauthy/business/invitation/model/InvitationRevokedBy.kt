package com.sympauthy.business.invitation.model

enum class InvitationRevokedBy {
    /** The invitation was revoked by an administrator via the admin API. */
    ADMIN,

    /** The invitation was revoked by the client that created it, via the client API. */
    CLIENT,

    /**
     * The invitation was revoked by this server at startup, because a bootstrap invitation of the same audience
     * was being created in its place.
     */
    BOOTSTRAP
}
