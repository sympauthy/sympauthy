package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import jakarta.inject.Singleton

/**
 * Resolves the [InteractiveFlowStepHandler] responsible for a given [InteractiveFlowStep], the
 * [InteractiveFlowCredentialApplier] applying credentials under it, and the [InteractiveFlowTypeHandler] responsible
 * for a given [InteractiveFlowType].
 */
@Singleton
class InteractiveFlowHandlerRegistry(
    handlers: List<InteractiveFlowStepHandler>,
    credentialAppliers: List<InteractiveFlowCredentialApplier>,
    flowTypeHandlers: List<InteractiveFlowTypeHandler>
) {

    private val handlersByStep = handlers.associateBy(InteractiveFlowStepHandler::step)

    private val credentialAppliersByStep = credentialAppliers
        .flatMap { applier -> applier.steps.map { it to applier } }
        .toMap()

    private val flowTypeHandlersByFlowType = flowTypeHandlers.associateBy(InteractiveFlowTypeHandler::flowType)

    /**
     * Return the [InteractiveFlowStepHandler] that owns the [step].
     *
     * Throws an internal [com.sympauthy.business.exception.BusinessException] if no handler is registered for
     * the step — a step without a handler is a programming error.
     */
    fun getForStep(step: InteractiveFlowStep): InteractiveFlowStepHandler {
        return handlersByStep[step]
            ?: throw internalBusinessExceptionOf(
                "flow.step.unsupported",
                "step" to step.name
            )
    }

    /**
     * Return the [InteractiveFlowCredentialApplier] applying credentials under the [step].
     *
     * Throws the internal `flow.step.credential_unsupported` if none is registered for the purpose: a step
     * is only asked for one when a credential can be applied under it.
     */
    fun getCredentialApplierForStep(step: InteractiveFlowStep): InteractiveFlowCredentialApplier {
        return credentialAppliersByStep[step]
            ?: throw internalBusinessExceptionOf(
                "flow.step.credential_unsupported",
                "step" to step.name
            )
    }

    /**
     * Return the [InteractiveFlowTypeHandler] that owns the [flowType].
     *
     * Throws the internal `flow.flow_type.unsupported` if no handler is registered for the flow — a flow without a
     * handler is a programming error.
     */
    fun getForFlowType(flowType: InteractiveFlowType): InteractiveFlowTypeHandler {
        return flowTypeHandlersByFlowType[flowType]
            ?: throw internalBusinessExceptionOf(
                "flow.flow_type.unsupported",
                "flowType" to flowType.name
            )
    }
}
