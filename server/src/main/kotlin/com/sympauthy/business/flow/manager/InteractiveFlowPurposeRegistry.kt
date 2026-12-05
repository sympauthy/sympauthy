package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowType
import jakarta.inject.Singleton

/**
 * Resolves the [InteractiveFlowPurposeHandler] responsible for a given [InteractiveFlowPurpose], the
 * [InteractiveFlowCredentialApplier] applying credentials under it, and the [InteractiveFlowTypeHandler] responsible
 * for a given [InteractiveFlowType].
 */
@Singleton
class InteractiveFlowPurposeRegistry(
    handlers: List<InteractiveFlowPurposeHandler>,
    credentialAppliers: List<InteractiveFlowCredentialApplier>,
    flowTypeHandlers: List<InteractiveFlowTypeHandler>
) {

    private val handlersByPurpose = handlers.associateBy(InteractiveFlowPurposeHandler::purpose)

    private val credentialAppliersByPurpose = credentialAppliers
        .flatMap { applier -> applier.purposes.map { it to applier } }
        .toMap()

    private val flowTypeHandlersByFlowType = flowTypeHandlers.associateBy(InteractiveFlowTypeHandler::flowType)

    /**
     * Return the [InteractiveFlowPurposeHandler] that owns the [purpose].
     *
     * Throws an internal [com.sympauthy.business.exception.BusinessException] if no handler is registered for
     * the purpose — a purpose without a handler is a programming error.
     */
    fun getForPurpose(purpose: InteractiveFlowPurpose): InteractiveFlowPurposeHandler {
        return handlersByPurpose[purpose]
            ?: throw internalBusinessExceptionOf(
                "flow.purpose.unsupported",
                "purpose" to purpose.name
            )
    }

    /**
     * Return the [InteractiveFlowCredentialApplier] applying credentials under the [purpose].
     *
     * Throws the internal `flow.purpose.credential_unsupported` if none is registered for the purpose: a purpose
     * is only asked for one when a credential can be applied under it.
     */
    fun getCredentialApplierForPurpose(purpose: InteractiveFlowPurpose): InteractiveFlowCredentialApplier {
        return credentialAppliersByPurpose[purpose]
            ?: throw internalBusinessExceptionOf(
                "flow.purpose.credential_unsupported",
                "purpose" to purpose.name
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
