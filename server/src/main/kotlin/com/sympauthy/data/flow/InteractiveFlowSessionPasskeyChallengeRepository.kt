package com.sympauthy.data.flow

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface InteractiveFlowSessionPasskeyChallengeRepository :
    CoroutineCrudRepository<InteractiveFlowSessionPasskeyChallengeEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionPasskeyChallengeEntity?

    /**
     * Delete the challenge of [sessionId] where it is still [challenge], and answer how many rows that removed: none
     * where another ceremony consumed it first.
     */
    suspend fun deleteBySessionIdAndChallenge(sessionId: UUID, challenge: ByteArray): Int

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
