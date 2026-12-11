package com.sympauthy.data.sharedsignals

import io.micronaut.data.annotation.Query
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime

/**
 * Repository for [StreamVerificationEntity], the verification event each client last asked of its stream.
 */
interface StreamVerificationRepository : CoroutineCrudRepository<StreamVerificationEntity, String> {

    /**
     * Answer what time the database thinks it is: the clock every instance measures the interval by.
     */
    @Query("SELECT LOCALTIMESTAMP")
    suspend fun now(): LocalDateTime

    /**
     * Record a verification [clientId] asked for at [requestDate], unless it last asked for one after [due], and
     * answer 1 where it was recorded and 0 where it was not.
     *
     * One statement, so the answer does not depend on the isolation level: of two requests arriving together on two
     * instances, the second blocks on the row, reads it as the first left it, and records nothing. On PostgreSQL, a
     * first request finding no row inserts it, and never raises the unique violation PostgreSQL would abort the
     * transaction on. On H2, two first requests arriving together may both find no row, and the second then raises
     * that violation, which the caller reads as a request not recorded.
     */
    suspend fun recordIfDue(clientId: String, requestDate: LocalDateTime, due: LocalDateTime): Int
}
