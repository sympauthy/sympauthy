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
 * PostgreSQL. [claimExpiredIds] is the claim in `docs/standards/locking-standard.md`.
 */
interface AuditEventRepository : CoroutineCrudRepository<AuditEventEntity, UUID> {

    /**
     * The ids of up to [limit] events recorded before [cutoff], oldest first, locked and none another transaction
     * holds: the sweep deletes them by id, and reads nothing else of them.
     */
    @Query(
        """
        SELECT id FROM audit_events
        WHERE creation_date < :cutoff
        ORDER BY creation_date
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """
    )
    suspend fun claimExpiredIds(cutoff: LocalDateTime, limit: Int): List<UUID>

    suspend fun deleteByIdIn(ids: List<UUID>): Int
}
