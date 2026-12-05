package com.sympauthy.business.flow.step.confirm.model

import com.sympauthy.business.flow.model.InteractiveFlowStep

/**
 * Who initiated the action an [InteractiveFlowStep.CONFIRM] gate asks the end-user to approve.
 */
enum class ConfirmInitiatedBy {
    /**
     * A client, named by [InteractiveFlowSessionStepConfirm.clientId].
     */
    CLIENT,

    /**
     * An administrator, through the admin API.
     */
    ADMIN
}
