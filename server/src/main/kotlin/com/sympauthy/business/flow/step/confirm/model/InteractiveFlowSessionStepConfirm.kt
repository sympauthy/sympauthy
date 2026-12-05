package com.sympauthy.business.flow.step.confirm.model

import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import java.time.LocalDateTime
import java.util.*

/**
 * The parameter of an [InteractiveFlowStep.CONFIRM] gate: what the signed-in end-user is being asked to
 * approve and who initiated it, attached to an [InteractiveFlowSession].
 *
 * Keyed by [sessionId] and fetched via
 * [com.sympauthy.business.flow.step.confirm.manager.ConfirmInteractiveFlowStepManager], never carried on the
 * session itself. Stored when a client-initiated flow prepends the [InteractiveFlowStep.CONFIRM] gate.
 */
data class InteractiveFlowSessionStepConfirm(
    /**
     * Identifier of the [InteractiveFlowSession] this confirm parameter is attached to.
     */
    val sessionId: UUID,

    /**
     * The action the end-user is asked to approve.
     */
    val action: ConfirmActionType,

    /**
     * The identifier of the client that initiated the action on the end-user's behalf, or null when the action
     * was initiated by an administrator.
     */
    val clientId: String? = null,

    /**
     * When the end-user approved the action, or null while the confirmation is still pending. Acts as the
     * resolved marker for the [InteractiveFlowStep.CONFIRM] step.
     */
    val confirmedDate: LocalDateTime? = null,
) {
    /**
     * Whether the end-user has approved the action.
     */
    val confirmed: Boolean get() = confirmedDate != null

    /**
     * Who initiated the action, which the confirm record says by naming a client or none.
     */
    val initiatedBy: ConfirmInitiatedBy
        get() = if (clientId != null) ConfirmInitiatedBy.CLIENT else ConfirmInitiatedBy.ADMIN
}
