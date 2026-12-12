package com.sympauthy.data.flow.step.mfaenrollment

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepMfaEnrollmentRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepMfaEnrollmentEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepMfaEnrollmentEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
