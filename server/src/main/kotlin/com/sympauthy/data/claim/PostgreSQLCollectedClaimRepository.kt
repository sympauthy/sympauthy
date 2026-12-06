package com.sympauthy.data.claim

import com.sympauthy.platform.database.DefaultDataSourceIsPostgreSQL
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.query.builder.sql.Dialect.POSTGRES
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import java.time.LocalDateTime
import java.util.*

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsPostgreSQL::class)
@R2dbcRepository(dialect = POSTGRES)
interface PostgreSQLCollectedClaimRepository : CollectedClaimRepository {

    @Query(
        """
        UPDATE collected_claims SET
        verification_date = CASE WHEN verified IS TRUE THEN verification_date ELSE :verificationDate END,
        verified = TRUE
        WHERE user_id = :userId AND claim = :claim AND value = :value
        """
    )
    override suspend fun updateClaimsToVerified(
        userId: UUID,
        claim: String,
        value: String,
        verificationDate: LocalDateTime
    ): Int
}
