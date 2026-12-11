package com.sympauthy.data.audit

import io.micronaut.data.annotation.Query
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

/**
 * Repository for [AuditEventEntity], the security events the server recorded.
 *
 * The sweep claims a bounded batch rather than issuing one unbounded `DELETE`, as the security context's does: the
 * size of that statement is whatever lowering `audit.retention` makes it, and `DELETE … LIMIT` is no part of
 * PostgreSQL. [claimExpired] is the claim in `docs/standards/locking-standard.md`.
 */
interface AuditEventRepository : CoroutineCrudRepository<AuditEventEntity, UUID> {

    @Query(
        """
        SELECT * FROM audit_events
        WHERE creation_date < :cutoff
        ORDER BY creation_date
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """
    )
    suspend fun claimExpired(cutoff: LocalDateTime, limit: Int): List<AuditEventEntity>

    suspend fun deleteByIdIn(ids: List<UUID>): Int
}
