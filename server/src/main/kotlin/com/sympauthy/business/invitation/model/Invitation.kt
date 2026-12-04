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
    val createdBy: InvitationActor,
    val consumedByUserId: UUID?,
    val createdAt: LocalDateTime,
    val expiresAt: LocalDateTime,
    val consumedAt: LocalDateTime?,
    val revokedAt: LocalDateTime?,
    /**
     * Who revoked the invitation. Null unless it is revoked.
     */
    val revokedBy: InvitationActor?,
) : Expirable {
    override val expirationDate: LocalDateTime get() = expiresAt
}
