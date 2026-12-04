package com.sympauthy.business.flow.auth.model

import com.sympauthy.business.validationcode.model.ValidationCodeMedia

/**
 * Summary of the current progress of an ongoing OAuth2 authorization flow session.
 *
 * Computed internally by
 * [com.sympauthy.business.flow.auth.manager.OAuth2AuthorizeInteractiveFlowPurposeHandler] to decide the
 * next step; exclusive to the OAuth2 authorize purpose.
 */
data class OAuth2AuthorizeInteractiveFlowStatus(
    /**
     * True if no user has been authenticated for this flow yet.
     */
    val missingUser: Boolean = false,
    /**
     * True if we are missing some required claims from the end-user, and they must be collected by the client.
     */
    val missingRequiredClaims: Boolean = false,
    /**
     * True if the invitation of the flow proposes a value for a claim the end-user has not answered on the claims
     * step yet.
     */
    val awaitingProposedClaims: Boolean = false,
    /**
     * List of media we must send a validation code too according to the claims collected from the end-user.
     */
    val missingMediaForClaimValidation: List<ValidationCodeMedia> = emptyList(),
)
