package com.sympauthy.data.flow.step.passwordreset

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepPasswordResetRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepPasswordResetEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepPasswordResetEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
