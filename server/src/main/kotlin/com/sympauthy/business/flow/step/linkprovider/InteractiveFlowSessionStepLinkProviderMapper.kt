package com.sympauthy.business.flow.step.linkprovider

import com.sympauthy.data.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionStepLinkProviderEntity] to the
 * [InteractiveFlowSessionStepLinkProvider] business model.
 */
@Singleton
class InteractiveFlowSessionStepLinkProviderMapper {

    fun toInteractiveFlowSessionStepLinkProvider(
        entity: InteractiveFlowSessionStepLinkProviderEntity
    ): InteractiveFlowSessionStepLinkProvider {
        return InteractiveFlowSessionStepLinkProvider(
            sessionId = entity.sessionId,
            providerId = entity.providerId,
            subject = entity.subject,
        )
    }
}
