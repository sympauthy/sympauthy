package com.sympauthy.data.sharedsignals

import com.sympauthy.platform.database.DefaultDataSourceIsPostgreSQL
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.query.builder.sql.Dialect.POSTGRES
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import java.time.LocalDateTime

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsPostgreSQL::class)
@R2dbcRepository(dialect = POSTGRES)
interface PostgreSQLStreamVerificationRepository : StreamVerificationRepository {

    @Query(
        """
        INSERT INTO stream_verifications (client_id, request_date)
        VALUES (:clientId, :requestDate)
        ON CONFLICT (client_id) DO UPDATE SET request_date = EXCLUDED.request_date
        WHERE stream_verifications.request_date <= :due
        """
    )
    override suspend fun recordIfDue(clientId: String, requestDate: LocalDateTime, due: LocalDateTime): Int
}
