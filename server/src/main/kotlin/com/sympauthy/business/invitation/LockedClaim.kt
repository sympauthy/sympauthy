package com.sympauthy.business.invitation

import com.sympauthy.business.claim.EnabledClaim

/**
 * A [claim] an invitation locks, with the [value] the account it brings receives for it, cleaned as [claim]
 * holds it.
 */
data class LockedClaim(
    val claim: EnabledClaim,
    val value: Any
)
