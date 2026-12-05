package com.sympauthy.business.flow.step.claims.manager

import com.sympauthy.business.claim.manager.ConsentAwareClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mfa.manager.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.model.SessionInvitationClaims
import com.sympauthy.business.user.model.User
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * Manager of the claims step: the claims the claims page collects from the account of an interactive flow session,
 * and the values the end-user submits there.
 *
 * Everything about the claims is the audience's, resolved from the client the session's authorization names: what
 * is required, what is read back as collected, and what the page offers.
 *
 * **It acts on nothing while the session's second factor is still to be passed.** The page shows the values the
 * account holds and changes them, so a person holding an account's password, and not its second factor, neither
 * reads them nor writes them; see `docs/design/interactive-flow.md`.
 */
@Singleton
class ClaimsInteractiveFlowStepManager(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val consentAwareClaimManager: ConsentAwareClaimManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) {

    /**
     * Return the claims the claims page collects from the account of [session], as
     * [ConsentAwareClaimManager.listClaimsCollectedInFlowBySession] answers them, or none while the session's second
     * factor is still to be passed.
     */
    suspend fun listCollectableClaims(session: OnGoingInteractiveFlowSession): List<EnabledClaim> {
        if (mfaManager.isMfaPending(session)) return emptyList()
        return consentAwareClaimManager.listClaimsCollectedInFlowBySession(session)
    }

    /**
     * Return what the invitation bound to [session] does to the [claims] the page collects, as
     * [OAuth2AuthorizeInteractiveFlowTypeManager.listInvitationClaims] answers it.
     */
    suspend fun listInvitationClaims(
        session: OnGoingInteractiveFlowSession,
        claims: List<EnabledClaim>
    ): SessionInvitationClaims {
        return authorizationManager.listInvitationClaims(
            session = session,
            oauth2 = authorizationManager.fetchOAuth2(session),
            claims = claims
        )
    }

    /**
     * Apply what the end-user submitted on the claims page to the account [user] of [session]. [toUpdates] turns the
     * submission into updates given what the session's invitation does to the claims the page collects, and each
     * update is written through the flow's door of its claim, as [ConsentAwareCollectedClaimManager.updateInFlow]
     * does, and return the session as it now stands: no longer showing the page only because the end-user went back
     * to it. Nothing is read or written, and [toUpdates] is not called, while the session's second factor is still to
     * be passed.
     */
    suspend fun collectClaims(
        session: OnGoingInteractiveFlowSession,
        user: User,
        toUpdates: (SessionInvitationClaims) -> List<CollectedClaimUpdate>
    ): OnGoingInteractiveFlowSession {
        if (mfaManager.isMfaPending(session)) return session
        val oauth2 = authorizationManager.fetchOAuth2(session)
        val client = authorizationManager.getClient(oauth2)
        val consentedScopes = oauth2.consentedScopes
        val collectableClaims = consentedScopes
            ?.let { consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(client, it) }
            ?: emptyList()
        val invitationClaims = authorizationManager.listInvitationClaims(
            session = session,
            oauth2 = oauth2,
            claims = collectableClaims
        )
        consentAwareCollectedClaimManager.updateInFlow(
            user = user,
            client = client,
            updates = toUpdates(invitationClaims),
            consentedScopes = consentedScopes ?: emptyList()
        )
        return sessionManager.clearReopenedStep(session, InteractiveFlowStep.CLAIMS)
    }

    /**
     * Return the claims the account [userId] of [session] still owes the audience of the client [oauth2] names: the
     * identifier claims and the claims the audience requires within the scopes consented that hold no value, then the
     * claims the invitation proposes that the end-user has not answered. None once the claims page has nothing left
     * to ask.
     *
     * A claim restricted to another audience never holds up a flow that did not start from it. A claim the session's
     * invitation proposes is awaited until the person answers it on the claims page, with a value or without one: the
     * invitation does not write a proposed value, so a page skipped would drop it unseen.
     */
    internal suspend fun listMissingClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize
    ): List<EnabledClaim> {
        val consentedScopes = oauth2.consentedScopes ?: emptyList()
        val client = authorizationManager.getClient(oauth2)
        val collectedClaims = consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
            userId = userId,
            client = client,
            consentedScopes = consentedScopes
        )
        val missingClaims = consentAwareCollectedClaimManager.listMissingIdentifierAndRequiredClaimsInFlow(
            collectedClaims, client, consentedScopes
        )
        // Most authorizations carry no invitation, and they are spared evaluating the flow's door of every claim.
        val unansweredProposedClaims = if (oauth2.invitationId != null) {
            authorizationManager
                .listInvitationClaims(
                    session = session,
                    oauth2 = oauth2,
                    claims = consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(client, consentedScopes)
                )
                .proposedClaims
                .map { it.claim }
        } else {
            emptyList()
        }
        return (missingClaims + unansweredProposedClaims).distinct()
    }
}
