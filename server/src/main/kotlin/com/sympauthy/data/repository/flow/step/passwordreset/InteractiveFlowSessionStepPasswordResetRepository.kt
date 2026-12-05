package com.sympauthy.data.repository.flow.step.passwordreset

import com.sympauthy.data.model.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetEntity
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepPasswordResetRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepPasswordResetEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepPasswordResetEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
