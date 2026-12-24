package com.sympauthy.data.flow.step.consent

import io.micronaut.data.annotation.Id
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

interface InteractiveFlowSessionStepConsentRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepConsentEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepConsentEntity?

    suspend fun updateScopes(@Id sessionId: UUID, scopes: Array<String>, acceptedAt: LocalDateTime): Int

    suspend fun deleteBySessionId(sessionId: UUID): Int

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
