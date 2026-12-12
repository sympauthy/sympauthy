package com.sympauthy.data.mfa

import io.micronaut.data.annotation.Query
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.util.*

interface PasskeyRepository : CoroutineCrudRepository<PasskeyEntity, UUID> {

    suspend fun findByUserId(userId: UUID): List<PasskeyEntity>

    suspend fun existsByUserId(userId: UUID): Boolean

    /**
     * The passkey registered under [credentialId] by an account that exists: one a sign-up has not finished
     * creating is not one a sign-in may use.
     */
    suspend fun findByCredentialIdAndSessionIdIsNull(credentialId: ByteArray): PasskeyEntity?

    suspend fun findByIdAndSessionIdIsNull(id: UUID): PasskeyEntity?

    /**
     * The accounts among [userIds] holding a passkey, each once.
     */
    @Query("SELECT DISTINCT user_id FROM passkeys WHERE user_id IN (:userIds)")
    suspend fun findUserIdsByUserIdIn(userIds: Collection<UUID>): List<UUID>

    /**
     * Promote every passkey the account [userId] owns and the interactive flow session [sessionId] created, making
     * them permanent, and answer how many there were.
     */
    @Query("UPDATE passkeys SET session_id = NULL WHERE user_id = :userId AND session_id = :sessionId")
    suspend fun clearSessionId(userId: UUID, sessionId: UUID): Int

    /**
     * Collect the passkeys the accounts [userId] still hold provisionally, and answer how many there were.
     * Provisionality is re-asserted here rather than trusted from the read that selected them.
     */
    suspend fun deleteByUserIdInAndSessionIdIsNotNull(userId: List<UUID>): Int
}
