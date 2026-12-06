package com.sympauthy.business.invitation

import com.sympauthy.business.claim.EnabledClaim

/**
 * A [claim] an invitation proposes rather than writes, with the [value] the person is offered for it, cleaned as
 * [claim] holds it.
 */
data class ProposedClaim(
    val claim: EnabledClaim,
    val value: Any
)
