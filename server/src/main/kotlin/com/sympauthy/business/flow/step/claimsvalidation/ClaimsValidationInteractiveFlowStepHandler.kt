package com.sympauthy.business.flow.step.claimsvalidation

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.InteractiveFlowWalkContextOpener
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.CLAIMS_VALIDATION]: the end-user validates, on the claim
 * validation page, the claims of the account that hold a value and wait to be validated, one media at a time.
 *
 * Which media are left is [ClaimsValidationInteractiveFlowStepManager.listMediaToValidate]'s, and the codes are
 * sent and checked by the page through the same manager, only once the account has passed its second factor.
 */
@Singleton
class ClaimsValidationInteractiveFlowStepHandler(
    @Inject private val claimValidationManager: ClaimsValidationInteractiveFlowStepManager,
    @Inject private val walkContextOpener: InteractiveFlowWalkContextOpener,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CLAIMS_VALIDATION

    /**
     * The claim validation page for the first media a claim waits to be validated by.
     *
     * Throws the internal `flow.claims.missing_user` for a session holding no account, for the reason
     * [com.sympauthy.business.flow.step.claims.ClaimsInteractiveFlowStepHandler] gives.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val media = listMediaToValidate(walkContext)
        return media.firstOrNull()?.let { InteractiveFlowStepPage.ValidateClaims(it) }
    }

    /**
     * [PreparedUndo.Pass]: a claim validated is the account's, as the value it holds is, and the session records
     * nothing of it to undo.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo = PreparedUndo.Pass

    /**
     * The media a claim waits to be validated by. A claim is named only through its medium, so neither it nor the
     * value it holds reaches here.
     *
     * A session holding no account, a session that is no longer running, and a session whose authorization cannot
     * be read back, or whose client the configuration no longer declares, answer with the code unset.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val media = (session as? OnGoingInteractiveFlowSession)?.let { listMediaToValidateOrNull(it) }
        return listOf(DebugInformation.TextList("validation_media", media?.map { it.wireName }))
    }

    /**
     * Read outside any walk, so with a context of its own: a session no step can be walked on refuses with a
     * [BusinessException], answered here as nothing to say.
     */
    private suspend fun listMediaToValidateOrNull(session: OnGoingInteractiveFlowSession): List<ValidationCodeMedia>? {
        session.userId ?: return null
        return try {
            listMediaToValidate(walkContextOpener.open(session))
        } catch (_: BusinessException) {
            null
        }
    }

    private suspend fun listMediaToValidate(walkContext: InteractiveFlowWalkContext): List<ValidationCodeMedia> {
        // The claims first: they refuse a session holding no account before the record is read.
        val collectedClaims = walkContext.findClaimsCollectedInFlow()
        return claimValidationManager.listMediaToValidate(walkContext.getClient().audience, collectedClaims)
    }
}
