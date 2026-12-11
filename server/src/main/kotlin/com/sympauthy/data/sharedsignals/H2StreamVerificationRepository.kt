package com.sympauthy.data.sharedsignals

import com.sympauthy.platform.database.DefaultDataSourceIsH2
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.query.builder.sql.Dialect.H2
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import java.time.LocalDateTime

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsH2::class)
@R2dbcRepository(dialect = H2)
interface H2StreamVerificationRepository : StreamVerificationRepository {

    /**
     * The source's column is cast rather than bound bare: H2 derives its type from the statement alone, and a
     * parameter it was given no type for is refused before any of it runs.
     *
     * `readOnly = false` because Micronaut Data reads the operation off the statement's first keyword and has no
     * case for `MERGE`, so without it this would be wired up as a query and never run as a write.
     */
    @Query(
        """
        MERGE INTO stream_verifications AS held
        USING (SELECT CAST(:clientId AS text) AS client_id) AS asked
        ON held.client_id = asked.client_id
        WHEN MATCHED AND held.request_date <= :due THEN UPDATE SET request_date = :requestDate
        WHEN NOT MATCHED THEN INSERT (client_id, request_date) VALUES (asked.client_id, :requestDate)
        """,
        readOnly = false
    )
    override suspend fun recordIfDue(clientId: String, requestDate: LocalDateTime, due: LocalDateTime): Int
}
