package com.sympauthy.data.repository.flow.step.linkprovider

import com.sympauthy.data.model.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderEntity
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionStepLinkProviderRepository :
    CoroutineCrudRepository<InteractiveFlowSessionStepLinkProviderEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionStepLinkProviderEntity?

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
