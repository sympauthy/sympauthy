package com.sympauthy.business.invitation.model

import com.sympauthy.business.claim.model.EnabledClaim

/**
 * A [claim] an invitation proposes rather than writes, with the [value] the person is offered for it, cleaned as
 * [claim] holds it.
 */
data class ProposedClaim(
    val claim: EnabledClaim,
    val value: Any
)
