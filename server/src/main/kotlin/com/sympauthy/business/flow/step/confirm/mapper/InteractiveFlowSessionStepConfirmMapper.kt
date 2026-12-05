package com.sympauthy.business.flow.step.confirm.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.confirm.model.InteractiveFlowSessionStepConfirm
import com.sympauthy.data.model.flow.step.confirm.InteractiveFlowSessionStepConfirmEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionStepConfirmEntity] to the
 * [InteractiveFlowSessionStepConfirm] business model.
 *
 * If the row holds an action [ConfirmActionType] does not name, an internal [BusinessException]
 * "mapper.interactive_flow_session_step_confirm.invalid_property" is thrown.
 */
@Singleton
class InteractiveFlowSessionStepConfirmMapper {

    fun toInteractiveFlowSessionStepConfirm(
        entity: InteractiveFlowSessionStepConfirmEntity
    ): InteractiveFlowSessionStepConfirm {
        return InteractiveFlowSessionStepConfirm(
            sessionId = entity.sessionId,
            action = action(entity.action),
            clientId = entity.clientId,
            confirmedDate = entity.confirmedDate,
        )
    }

    /**
     * The action [action] names, refusing the row where it names none.
     */
    private fun action(action: String): ConfirmActionType {
        return try {
            ConfirmActionType.valueOf(action)
        } catch (e: IllegalArgumentException) {
            throw internalBusinessExceptionOf(
                detailsId = "mapper.interactive_flow_session_step_confirm.invalid_property",
                throwable = e,
                values = arrayOf("property" to "action")
            )
        }
    }
}
