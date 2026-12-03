package com.sympauthy.business.invitation.model

import com.sympauthy.business.claim.model.EnabledClaim

/**
 * A [claim] an invitation locks, with the [value] the account it brings receives for it, cleaned as [claim]
 * holds it.
 */
data class LockedClaim(
    val claim: EnabledClaim,
    val value: Any
)
