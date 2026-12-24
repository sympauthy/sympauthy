package com.sympauthy.business.flow.step.consent

import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionStepConsentEntity] to the [InteractiveFlowSessionStepConsent]
 * business model.
 */
@Singleton
class InteractiveFlowSessionStepConsentMapper {

    fun toInteractiveFlowSessionStepConsent(
        entity: InteractiveFlowSessionStepConsentEntity
    ): InteractiveFlowSessionStepConsent {
        return InteractiveFlowSessionStepConsent(
            sessionId = entity.sessionId,
            scopes = entity.scopes.toList(),
            acceptedAt = entity.acceptedAt,
        )
    }
}
