package com.sympauthy.business.invitation

import com.sympauthy.business.audit.AuditCause
import java.util.*

/**
 * Who created or revoked an invitation.
 */
sealed class InvitationActor {

    abstract val kind: InvitationActorKind

    /**
     * Identifier of the actor, read within its [kind].
     */
    abstract val id: String

    /**
     * The administrator whose access token acted through the admin API, named by their user identifier.
     */
    data class Admin(val userId: UUID) : InvitationActor() {
        override val kind = InvitationActorKind.ADMIN
        override val id: String get() = userId.toString()
    }

    /**
     * The client that acted through the client API.
     */
    data class Client(val clientId: String) : InvitationActor() {
        override val kind = InvitationActorKind.CLIENT
        override val id: String get() = clientId
    }

    /**
     * This server at startup, for the bootstrap invitation the configuration declares under [key]. As a revoker, it
     * is the bootstrap invitation being created in place of the one revoked.
     */
    data class Bootstrap(val key: String) : InvitationActor() {
        override val kind = InvitationActorKind.BOOTSTRAP
        override val id: String get() = key
    }
}

/**
 * The user identifier of this actor where it is an administrator, or null.
 */
val InvitationActor.userIdOrNull: UUID?
    get() = (this as? InvitationActor.Admin)?.userId

/**
 * The identifier of this actor where it is a client, or null.
 */
val InvitationActor.clientIdOrNull: String?
    get() = (this as? InvitationActor.Client)?.clientId

/**
 * Who this actor is as a recorded event names them: an administrator, a client, or the server itself for a bootstrap
 * invitation.
 */
fun InvitationActor.toAuditCause(): AuditCause = when (this) {
    is InvitationActor.Admin -> AuditCause.Administrator(userId)
    is InvitationActor.Client -> AuditCause.Client(clientId)
    is InvitationActor.Bootstrap -> AuditCause.Server
}
