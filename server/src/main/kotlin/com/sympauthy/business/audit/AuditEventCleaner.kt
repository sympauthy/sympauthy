package com.sympauthy.business.audit

import com.sympauthy.config.audit.AuditConfig
import com.sympauthy.config.audit.EnabledAuditConfig
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.platform.lock.LeasedJob.CLEAN_EXPIRED_AUDIT_EVENTS
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.telemetry.JobMetrics
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deletes the recorded events older than `audit.retention`, since they hold addresses and identifiers, which are
 * personal data kept no longer than they are read for.
 *
 * **It claims a bounded batch rather than issuing one `DELETE`**, as the security context's cleaner does and for its
 * reason: the size of that statement is whatever lowering the retention makes it.
 */
@Singleton
open class AuditEventCleaner(
    @Inject private val auditEventRepository: AuditEventRepository,
    @Inject private val uncheckedAuditConfig: AuditConfig,
    @Inject private val jobMetrics: JobMetrics
) {

    private val logger = loggerForClass()

    /** Whether the skip was said already: configuration is read once, so the next run would only repeat it. */
    private val skipSaid = AtomicBoolean(false)

    /**
     * Delete what has expired and answer how many events went, recorded under [CLEAN_EXPIRED_AUDIT_EVENTS].
     *
     * Answers zero without touching the table where the configuration did not parse, and says so once: no
     * retention says what expired means, and a sweep that never runs keeps addresses indefinitely.
     */
    suspend fun clean(): Int = deleteExpired().also {
        jobMetrics.recordDeletions(CLEAN_EXPIRED_AUDIT_EVENTS.leaseName, "audit_event", it.toLong())
    }

    private suspend fun deleteExpired(): Int {
        val retention = (uncheckedAuditConfig as? EnabledAuditConfig)?.retention
        if (retention == null) {
            if (skipSaid.compareAndSet(false, true)) {
                logger.warn {
                    "Not deleting expired security events: the configuration did not parse, so no retention " +
                        "says what expired means. Readiness reports which keys are at fault."
                }
            }
            return 0
        }
        val cutoff = LocalDateTime.now().minus(retention)
        var deleted = 0
        repeat(MAX_BATCHES) {
            val batch = deleteBatchBefore(cutoff)
            deleted += batch
            if (batch < BATCH_SIZE) return deleted
        }
        logger.debug { "Stopped after $MAX_BATCHES batches; the remaining expired events go on the next run." }
        return deleted
    }

    /**
     * Claim up to [BATCH_SIZE] expired events and delete them, in one transaction, answering how many there were.
     *
     * The rows the claim locks stay locked until the delete commits, so a run on another instance skips them and
     * takes the next batch instead of claiming the same rows and deleting none of them. Nothing writes an event
     * again once it is recorded, so the delete need not re-assert the claim's predicate.
     */
    @Transactional
    internal open suspend fun deleteBatchBefore(cutoff: LocalDateTime): Int {
        val claimed = auditEventRepository.claimExpiredIds(cutoff, BATCH_SIZE)
        if (claimed.isEmpty()) return 0
        auditEventRepository.deleteByIdIn(claimed)
        return claimed.size
    }

    private companion object {

        /** How many rows one transaction deletes, so no run holds a statement whose size a setting chose. */
        const val BATCH_SIZE = 1_000

        /** How many batches one run takes before leaving the rest to the next. */
        const val MAX_BATCHES = 100
    }
}
