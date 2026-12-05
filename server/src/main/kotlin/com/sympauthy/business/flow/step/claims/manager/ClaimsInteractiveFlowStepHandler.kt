package com.sympauthy.business.flow.step.claims.manager

import com.sympauthy.business.flow.step.claimsvalidation.manager.InteractiveAuthFlowSessionClaimValidationManager
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveAuthFlowSessionManager
import com.sympauthy.business.claim.manager.ConsentAwareClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.business.validationcode.model.ValidationCodeReason
import com.sympauthy.platform.util.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.CLAIMS]: the end-user gives the claims the audience
 * of the client still lacks from the account, on the claims step, then validates the ones to validate, on the claim
 * validation step.
 *
 * Everything about the claims is the audience's, resolved from the client the session's authorization names: what
 * is required, what is read back as collected, and what is left needing a validation code. Which claims a session
 * no client started would read is left to the first flow that needs it.
 *
 * The values are written by the steps themselves, and only once the account has passed its second factor, which
 * stands in front of this step as the follow-up of the one that established the account.
 */
@Singleton
class ClaimsInteractiveFlowStepHandler(
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val consentAwareClaimManager: ConsentAwareClaimManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager,
    @Inject private val claimValidationManager: InteractiveAuthFlowSessionClaimValidationManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CLAIMS

    /**
     * The claims step while a claim is missing, then the claim validation step for each media a claim waits to be
     * validated by.
     *
     * Throws the internal `flow.claims.missing_user` for a session holding no account: the step establishing one
     * stands in front of this one in every flow carrying it, so the walk reaches it only with one.
     */
    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        val userId = session.userId ?: throw internalBusinessExceptionOf("flow.claims.missing_user")
        val status = computeStatus(session, userId, oauth2Manager.fetchOAuth2(session))
        return when {
            status.missingClaims.isNotEmpty() -> InteractiveFlowStepPage.CollectClaims
            status.validationMedia.isNotEmpty() -> InteractiveFlowStepPage.ValidateClaims(status.validationMedia.first())
            else -> null
        }
    }

    /**
     * Why the end-user is stopped on the claims steps, without reading the account: the claims missing before
     * validation, and the media a claim holding a value waits to be validated by. A claim waiting for validation is
     * named only through its medium, so it never reaches this through its value.
     *
     * A session holding no account, a session that is no longer running, and a session whose authorization cannot
     * be read back, or whose client the configuration no longer declares, answer with the codes unset: what holds
     * them up, where anything does, is elsewhere.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val status = (session as? OnGoingInteractiveFlowSession)?.let { computeStatusOrNull(it) }
        return listOf(
            DebugInformation.TextList("missing_claims", status?.missingClaims?.map(EnabledClaim::id)),
            DebugInformation.TextList("validation_media", status?.validationMedia?.map { it.wireName })
        )
    }

    private suspend fun computeStatusOrNull(session: OnGoingInteractiveFlowSession): ClaimsStatus? {
        val userId = session.userId ?: return null
        if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) return null
        return try {
            val oauth2 = oauth2Manager.fetchOAuth2OrNull(session) ?: return null
            computeStatus(session, userId, oauth2)
        } catch (_: BusinessException) {
            null
        }
    }

    /**
     * Compute where the account [userId] of the ongoing [session] stands against what the audience of the client
     * [oauth2] names needs from it.
     *
     * A claim restricted to another audience neither holds up a flow that did not start from it nor is asked to be
     * confirmed by one. They are read once, through
     * [ConsentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow], which answers for both steps the flow
     * collects at — so the missing claims and the validation reasons are drawn from one list rather than each
     * assembling its own.
     *
     * A claim the session's invitation proposes is awaited until the person answers it on the claims step, with
     * a value or without one: the invitation does not write a proposed value, so a step skipped would drop it
     * unseen.
     */
    internal suspend fun computeStatus(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        oauth2: InteractiveFlowSessionOAuth2
    ): ClaimsStatus {
        val consentedScopes = oauth2.consentedScopes ?: emptyList()
        val client = oauth2Manager.getClient(oauth2)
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
            interactiveAuthFlowSessionManager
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
        val validationMedia = claimValidationManager.getReasonsToSendValidationCode(
            audience = client.audience,
            collectedClaims = collectedClaims
        )
            .map(ValidationCodeReason::media)
            .distinct()
        return ClaimsStatus(
            missingClaims = (missingClaims + unansweredProposedClaims).distinct(),
            validationMedia = validationMedia
        )
    }

    /**
     * Where an account stands against what the audience of a session's client needs from it.
     */
    internal data class ClaimsStatus(
        /**
         * The claims the claims step is still owed: the identifier claims and the claims the audience requires
         * within the scopes consented that hold no value, then the claims the invitation proposes that the
         * end-user has not answered.
         */
        val missingClaims: List<EnabledClaim> = emptyList(),
        /**
         * The media a claim holding a value waits to be validated by, which the claim validation step sends a code
         * through.
         */
        val validationMedia: List<ValidationCodeMedia> = emptyList(),
    )
}
