package com.sympauthy.data.flow.provider

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionProviderRepository :
    CoroutineCrudRepository<InteractiveFlowSessionProviderEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionProviderEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
