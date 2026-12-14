package com.sympauthy.data.flow.step.mfaenrollment

import io.micronaut.data.annotation.Id
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

interface InteractiveFlowSessionStepMfaEnrollmentRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepMfaEnrollmentEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepMfaEnrollmentEntity?

    suspend fun updateSecondChoiceSkippedDate(@Id sessionId: UUID, secondChoiceSkippedDate: LocalDateTime): Int

    suspend fun updateFirstChoicePassedOverDate(@Id sessionId: UUID, firstChoicePassedOverDate: LocalDateTime?): Int

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
