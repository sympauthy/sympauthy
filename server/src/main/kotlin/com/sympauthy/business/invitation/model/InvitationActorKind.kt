package com.sympauthy.business.invitation.model

/**
 * The kind of [InvitationActor] that created or revoked an invitation.
 */
enum class InvitationActorKind {
    /** An administrator, through the admin API. */
    ADMIN,

    /** A client, through the client API. */
    CLIENT,

    /** This server at startup, from a bootstrap invitation the configuration declares. */
    BOOTSTRAP
}
