package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import jakarta.inject.Singleton

/**
 * Resolves the [InteractiveFlowPurposeHandler] responsible for a given [InteractiveFlowPurpose], and the
 * [InteractiveFlowCredentialApplier] applying credentials under it.
 */
@Singleton
class InteractiveFlowPurposeRegistry(
    handlers: List<InteractiveFlowPurposeHandler>,
    credentialAppliers: List<InteractiveFlowCredentialApplier>
) {

    private val handlersByPurpose = handlers.associateBy(InteractiveFlowPurposeHandler::purpose)

    private val credentialAppliersByPurpose = credentialAppliers.associateBy(InteractiveFlowCredentialApplier::purpose)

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
}
