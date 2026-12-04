package com.sympauthy.business.invitation.model

import com.sympauthy.business.model.Expirable
import java.time.LocalDateTime
import java.util.*

data class Invitation(
    val id: UUID,
    val audienceId: String,
    val tokenPrefix: String,
    val claims: Map<String, String>?,
    /**
     * Identifiers of the claims of [claims] whose value the person redeeming the invitation is shown and cannot
     * sign up with another of. Empty where the invitation locks none. A lock says which value the account
     * holds and proves nothing about who controls it; `docs/design/claims.md` holds the rule.
     */
    val lockedClaims: List<String>,
    val note: String?,
    val status: InvitationStatus,
    val createdBy: InvitationCreatedBy,
    /**
     * Identifier of who created the invitation, read within [createdBy]: the user identifier of the administrator,
     * the identifier of the client, or the key the configuration declares the bootstrap invitation under.
     */
    val createdById: String,
    val consumedByUserId: UUID?,
    val createdAt: LocalDateTime,
    val expiresAt: LocalDateTime,
    val consumedAt: LocalDateTime?,
    val revokedAt: LocalDateTime?,
    val revokedBy: InvitationRevokedBy?,
    /**
     * Identifier of who revoked the invitation, read within [revokedBy] as [createdById] is within [createdBy].
     * Null where [revokedBy] is.
     */
    val revokedById: String?,
) : Expirable {
    override val expirationDate: LocalDateTime get() = expiresAt

    /**
     * Identifier of the administrator who created the invitation, or null where no administrator did.
     */
    val createdByUserId: UUID?
        get() = createdById.takeIf { createdBy == InvitationCreatedBy.ADMIN }?.let(UUID::fromString)

    /**
     * Identifier of the client that created the invitation, or null where no client did.
     */
    val createdByClientId: String?
        get() = createdById.takeIf { createdBy == InvitationCreatedBy.CLIENT }

    /**
     * Identifier of the administrator who revoked the invitation, or null where no administrator did.
     */
    val revokedByUserId: UUID?
        get() = revokedById?.takeIf { revokedBy == InvitationRevokedBy.ADMIN }?.let(UUID::fromString)

    /**
     * Identifier of the client that revoked the invitation, or null where no client did.
     */
    val revokedByClientId: String?
        get() = revokedById?.takeIf { revokedBy == InvitationRevokedBy.CLIENT }
}
