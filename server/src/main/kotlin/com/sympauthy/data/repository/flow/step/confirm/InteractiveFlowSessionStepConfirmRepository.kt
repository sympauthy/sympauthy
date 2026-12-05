package com.sympauthy.data.repository.flow.step.confirm

import com.sympauthy.data.model.flow.step.confirm.InteractiveFlowSessionStepConfirmEntity
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepConfirmRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepConfirmEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepConfirmEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
