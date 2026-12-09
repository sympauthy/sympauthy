package com.sympauthy.business.flow.step.confirm

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.CONFIRM].
 *
 * Gates the rest of the session on the signed-in end-user explicitly approving the action a client (or an
 * administrator) initiated on their behalf. While not approved, it presents the confirmation page
 * ([InteractiveFlowStepPage.Confirm]); the step resolves once the session's confirm record is marked confirmed
 * (the persisted [com.sympauthy.business.flow.step.confirm.InteractiveFlowSessionStepConfirm.confirmed] marker).
 *
 * The step has no terminal effect: the approval is recorded during its step, so the engine simply marks it
 * complete once resolved. Cancellation (denial) is an explicit flow-API action that marks the session
 * cancelled, handled outside this handler.
 */
@Singleton
class ConfirmInteractiveFlowStepHandler(
    @Inject private val confirmManager: ConfirmInteractiveFlowStepManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.CONFIRM

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val confirmed = confirmManager.fetchConfirmOrNull(session)?.confirmed ?: false
        return if (confirmed) null else InteractiveFlowStepPage.Confirm
    }

    /**
     * The approval is taken back, so the end-user is asked again: what they approved is carried out only once the
     * session completes.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (confirmManager.fetchConfirmOrNull(session)?.confirmed != true) return PreparedUndo.Pass
        return PreparedUndo.Apply { undone -> undone.also { confirmManager.markUnconfirmed(it) } }
    }

    /**
     * What the end-user is being asked to approve, who asked, and whether they have.
     *
     * A confirm record naming no client was initiated by an administrator, which `initiated_by` says: a
     * `client_id` with no value would read as a record that is missing rather than as one that is there and
     * names nobody.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val confirm = confirmManager.fetchConfirmOrNull(session)
        return listOf(
            DebugInformation.Text("action", confirm?.action?.wireName),
            DebugInformation.Text("initiated_by", confirm?.initiatedBy?.wireName),
            DebugInformation.Text("client_id", confirm?.clientId),
            DebugInformation.Date("confirmed_at", confirm?.confirmedDate)
        )
    }
}
