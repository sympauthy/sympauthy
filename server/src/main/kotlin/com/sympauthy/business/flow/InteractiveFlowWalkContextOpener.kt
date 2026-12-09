package com.sympauthy.business.flow

import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Opens the [InteractiveFlowWalkContext] of a walk, the one place one is built, so a read it gains is wired here and
 * in it alone.
 */
@Singleton
class InteractiveFlowWalkContextOpener(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
) {

    /**
     * Open what the steps of [session] share during one walk of them, for that walk alone.
     */
    fun open(session: OnGoingInteractiveFlowSession): InteractiveFlowWalkContext {
        return InteractiveFlowWalkContext(session, authorizationManager, consentAwareCollectedClaimManager)
    }
}
