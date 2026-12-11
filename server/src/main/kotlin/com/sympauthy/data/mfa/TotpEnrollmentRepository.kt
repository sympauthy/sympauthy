package com.sympauthy.data.mfa

import io.micronaut.data.annotation.Query
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

interface TotpEnrollmentRepository : CoroutineCrudRepository<TotpEnrollmentEntity, UUID> {

    suspend fun findByUserId(userId: UUID): List<TotpEnrollmentEntity>

    suspend fun findByUserIdAndConfirmedDateIsNotNull(userId: UUID): List<TotpEnrollmentEntity>

    suspend fun findByUserIdAndEnrollingSessionId(userId: UUID, enrollingSessionId: UUID): List<TotpEnrollmentEntity>

    suspend fun existsByUserIdAndConfirmedDateIsNotNull(userId: UUID): Boolean

    /**
     * The accounts among [userIds] holding a confirmed enrollment, each once, read without the secrets.
     */
    @Query(
        "SELECT DISTINCT user_id FROM totp_enrollments WHERE user_id IN (:userIds) AND confirmed_date IS NOT NULL"
    )
    suspend fun findConfirmedUserIdsByUserIdIn(userIds: Collection<UUID>): List<UUID>

    suspend fun findByIdAndSessionIdIsNull(id: UUID): TotpEnrollmentEntity?

    /**
     * Confirm the enrollment [id] at [confirmedDate], releasing it from the interactive flow session it was
     * waiting in.
     */
    @Query(
        "UPDATE totp_enrollments SET confirmed_date = :confirmedDate, enrolling_session_id = NULL WHERE id = :id"
    )
    suspend fun confirm(id: UUID, confirmedDate: LocalDateTime)

    suspend fun deleteByUserIdAndConfirmedDateIsNull(userId: UUID): Int

    suspend fun deleteByEnrollingSessionIdIn(enrollingSessionIds: List<UUID>): Int

    /**
     * Promote every enrollment the account [userId] owns and the interactive flow session
     * [sessionId] created, making them permanent, and answer how many there were.
     *
     * Orthogonal to [TotpEnrollmentEntity.confirmedDate]: an enrollment can be provisional and confirmed at
     * once — the second factor is proven, the account it protects is not yet an account.
     */
    @Query("UPDATE totp_enrollments SET session_id = NULL WHERE user_id = :userId AND session_id = :sessionId")
    suspend fun clearSessionId(userId: UUID, sessionId: UUID): Int

    /**
     * Collect the enrollments the accounts [userId] still hold provisionally, and answer how many there
     * were. Provisionality is re-asserted here rather than trusted from the read that selected them.
     */
    suspend fun deleteByUserIdInAndSessionIdIsNotNull(userId: List<UUID>): Int
}
