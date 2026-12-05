package com.sympauthy.business.flow.type.oauth2authorize.model

import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.invitation.model.ProposedClaim

/**
 * What the invitation bound to an interactive flow session does to the claims a step lists: the ones it locks,
 * and the ones it proposes that the person has not answered yet.
 */
data class SessionInvitationClaims(
    val lockedClaims: List<LockedClaim>,
    val proposedClaims: List<ProposedClaim>
) {
    companion object {
        /** An invitation doing nothing to the claims, or no invitation at all. */
        val NONE = SessionInvitationClaims(lockedClaims = emptyList(), proposedClaims = emptyList())
    }
}
