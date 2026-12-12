package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.data.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionStepReauthenticationEntity] to the
 * [InteractiveFlowSessionStepReauthentication] business model.
 */
@Singleton
class InteractiveFlowSessionStepReauthenticationMapper {

    fun toInteractiveFlowSessionStepReauthentication(
        entity: InteractiveFlowSessionStepReauthenticationEntity
    ): InteractiveFlowSessionStepReauthentication {
        return InteractiveFlowSessionStepReauthentication(
            sessionId = entity.sessionId,
            userId = entity.userId,
            primaryCredentialProvenDate = entity.primaryCredentialProvenDate,
            passkeyId = entity.passkeyId,
        )
    }
}
