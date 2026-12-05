package com.sympauthy.business.flow.step.claimsvalidation.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.platform.util.wireName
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
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val claimValidationManager: ClaimsValidationInteractiveFlowStepManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CLAIMS_VALIDATION

    /**
     * The claim validation page for the first media a claim waits to be validated by.
     *
     * Throws the internal `flow.claims.missing_user` for a session holding no account, for the reason
     * [com.sympauthy.business.flow.step.claims.manager.ClaimsInteractiveFlowStepHandler] gives.
     */
    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        val userId = session.userId ?: throw internalBusinessExceptionOf("flow.claims.missing_user")
        val media = claimValidationManager.listMediaToValidate(userId, authorizationManager.fetchOAuth2(session))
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

    private suspend fun listMediaToValidateOrNull(session: OnGoingInteractiveFlowSession): List<ValidationCodeMedia>? {
        val userId = session.userId ?: return null
        val oauth2 = authorizationManager.fetchReadableOAuth2OrNull(session) ?: return null
        return try {
            claimValidationManager.listMediaToValidate(userId, oauth2)
        } catch (_: BusinessException) {
            null
        }
    }
}
