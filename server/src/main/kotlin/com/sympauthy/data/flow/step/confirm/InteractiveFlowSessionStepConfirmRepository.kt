package com.sympauthy.data.flow.step.confirm

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepConfirmRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepConfirmEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepConfirmEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
