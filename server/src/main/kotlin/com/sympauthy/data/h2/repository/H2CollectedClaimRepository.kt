package com.sympauthy.data.h2.repository

import com.sympauthy.data.h2.DefaultDataSourceIsH2
import com.sympauthy.data.repository.CollectedClaimRepository
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.query.builder.sql.Dialect.H2
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import java.time.LocalDateTime
import java.util.*

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsH2::class)
@R2dbcRepository(dialect = H2)
interface H2CollectedClaimRepository : CollectedClaimRepository {

    @Query(
        """
        UPDATE collected_claims SET
        verification_date = CASE WHEN verified IS TRUE THEN verification_date ELSE :verificationDate END,
        verified = TRUE
        WHERE user_id = :userId AND claim = :claim AND `value` = :value
        """
    )
    override suspend fun updateClaimsToVerified(
        userId: UUID,
        claim: String,
        value: String,
        verificationDate: LocalDateTime
    ): Int
}
