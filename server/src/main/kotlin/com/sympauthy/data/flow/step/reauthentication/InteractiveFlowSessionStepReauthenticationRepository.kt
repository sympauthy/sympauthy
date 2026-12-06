package com.sympauthy.data.flow.step.reauthentication

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepReauthenticationRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepReauthenticationEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepReauthenticationEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
