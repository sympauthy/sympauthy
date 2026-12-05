package com.sympauthy.business.flow.step.claims.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.CLAIMS]: the end-user gives, on the claims page, the claims
 * the audience of the client still lacks from the account.
 *
 * What the account still owes is [ClaimsInteractiveFlowStepManager.listMissingClaims]'s, and the values are written
 * by the page through the same manager, only once the account has passed its second factor, which stands in front of
 * this step as the follow-up of the one that established the account.
 */
@Singleton
class ClaimsInteractiveFlowStepHandler(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val claimsManager: ClaimsInteractiveFlowStepManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CLAIMS

    override val pageServedBeside = setOf(InteractiveFlowStep.CLAIMS_VALIDATION)

    /**
     * The claims page while a claim is missing, and while the end-user, having gone back to it, has not submitted it
     * again.
     *
     * Throws the internal `flow.claims.missing_user` for a session holding no account: the step establishing one
     * stands in front of this one in every type carrying it, so the walk reaches it only with one.
     */
    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        val userId = session.userId ?: throw internalBusinessExceptionOf("flow.claims.missing_user")
        val missingClaims = claimsManager.listMissingClaims(session, userId, authorizationManager.fetchOAuth2(session))
        return if (missingClaims.isNotEmpty() || session.reopenedStep == step) {
            InteractiveFlowStepPage.CollectClaims
        } else {
            null
        }
    }

    /**
     * The claims page is shown again, with the values collected, until the end-user submits it. [PreparedUndo.Pass]
     * where it collects nothing the page would show — a claim only the account's identifier, or none at all — since
     * the end-user never saw it.
     *
     * The values submitted stay: each is one the account's owner gave, and stays true of the account whether or not
     * the flow carries on.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (claimsManager.listCollectableClaims(session).isEmpty()) return PreparedUndo.Pass
        return PreparedUndo.Apply { sessionManager.setReopenedStep(it, step) }
    }

    /**
     * Which claims keep the end-user on the claims page, named without reading the account.
     *
     * A session holding no account, a session that is no longer running, and a session whose authorization cannot
     * be read back, or whose client the configuration no longer declares, answer with the code unset: what holds
     * them up, where anything does, is elsewhere.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val missingClaims = (session as? OnGoingInteractiveFlowSession)?.let { listMissingClaimsOrNull(it) }
        return listOf(DebugInformation.TextList("missing_claims", missingClaims?.map(EnabledClaim::id)))
    }

    private suspend fun listMissingClaimsOrNull(session: OnGoingInteractiveFlowSession): List<EnabledClaim>? {
        val userId = session.userId ?: return null
        val oauth2 = authorizationManager.fetchReadableOAuth2OrNull(session) ?: return null
        return try {
            claimsManager.listMissingClaims(session, userId, oauth2)
        } catch (_: BusinessException) {
            null
        }
    }
}
