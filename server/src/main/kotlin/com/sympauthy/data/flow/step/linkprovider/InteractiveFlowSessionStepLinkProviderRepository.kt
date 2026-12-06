package com.sympauthy.data.flow.step.linkprovider

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepLinkProviderRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepLinkProviderEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepLinkProviderEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
