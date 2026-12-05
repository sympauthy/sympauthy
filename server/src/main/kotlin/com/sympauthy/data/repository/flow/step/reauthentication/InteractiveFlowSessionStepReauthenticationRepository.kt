package com.sympauthy.data.repository.flow.step.reauthentication

import com.sympauthy.data.model.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationEntity
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepReauthenticationRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepReauthenticationEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepReauthenticationEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
