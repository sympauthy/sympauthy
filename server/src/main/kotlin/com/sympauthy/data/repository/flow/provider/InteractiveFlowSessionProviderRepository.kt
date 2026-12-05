package com.sympauthy.data.repository.flow.provider

import com.sympauthy.data.model.flow.provider.InteractiveFlowSessionProviderEntity
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionProviderRepository :
    CoroutineCrudRepository<InteractiveFlowSessionProviderEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionProviderEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
