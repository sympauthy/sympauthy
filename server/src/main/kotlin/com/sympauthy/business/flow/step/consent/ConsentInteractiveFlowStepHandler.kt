package com.sympauthy.business.flow.step.consent

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.CONSENT]: the end-user consents, on the consent page, to the
 * consentable scopes the authorization asks for that they have not consented to yet.
 *
 * Which scopes the page asks about is [ConsentInteractiveFlowStepManager.listScopesToAsk]'s, and what the end-user
 * accepts is kept on the step's record until the session completes, when the authorization records it in their
 * consent. Declining is leaving the flow, handled outside this handler.
 */
@Singleton
class ConsentInteractiveFlowStepHandler(
    @Inject private val consentStepManager: ConsentInteractiveFlowStepManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CONSENT

    /**
     * The consent page, listing the scopes it asks about, until the end-user has accepted every one of them; nothing
     * where it asks about none.
     *
     * What it asks is read at every walk, and an acceptance settles the step only while it covers what is asked now: a
     * consent revoked after the end-user accepted puts a scope back in front of them, as the page did not show it.
     *
     * Throws the internal `flow.consent.missing_user` for a session holding no account: the step establishing one
     * stands in front of this one in every type carrying it, so the walk reaches it only with one.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val userId = session.userId ?: throw internalBusinessExceptionOf("flow.consent.missing_user")
        val scopes = consentStepManager.listScopesToAsk(
            userId = userId,
            oauth2 = walkContext.fetchOAuth2(),
            client = walkContext.getClient()
        )
        if (scopes.isEmpty()) return null
        val acceptedScopes = consentStepManager.fetchConsentOrNull(session)?.scopes.orEmpty()
        return if (acceptedScopes.containsAll(scopes)) null else InteractiveFlowStepPage.Consent(scopes)
    }

    /**
     * What the end-user accepted is withdrawn, so the consent page asks them again: it is recorded in their consent
     * only once the session completes. [PreparedUndo.Pass] where they accepted nothing, the page never having been
     * shown.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (consentStepManager.fetchConsentOrNull(session) == null) return PreparedUndo.Pass
        return PreparedUndo.Apply { undone -> undone.also { consentStepManager.markWithdrawn(it) } }
    }

    /**
     * The scopes the end-user accepted on the consent page and when, both unset until they accept.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val consent = consentStepManager.fetchConsentOrNull(session)
        return listOf(
            DebugInformation.TextList("accepted_scopes", consent?.scopes),
            DebugInformation.Date("accepted_at", consent?.acceptedAt)
        )
    }
}
