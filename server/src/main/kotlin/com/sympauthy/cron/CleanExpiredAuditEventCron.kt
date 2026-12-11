package com.sympauthy.cron

import com.sympauthy.business.audit.AuditEventCleaner
import com.sympauthy.platform.lock.JobLeaseManager
import com.sympauthy.platform.lock.LeasedJob.CLEAN_EXPIRED_AUDIT_EVENTS
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.server.BackgroundScope
import io.micronaut.scheduling.annotation.Scheduled
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.launch

/**
 * Deletes the recorded security events older than `audit.retention`.
 *
 * The lease keeps a deployment of several instances from sweeping several times over; the sweep stays correct
 * when it runs twice, as `docs/standards/locking-standard.md` requires of a leased job, because it deletes what is
 * committed-expired, which is the same set on every instance.
 */
@Singleton
class CleanExpiredAuditEventCron(
    @Inject private val auditEventCleaner: AuditEventCleaner,
    @Inject private val jobLeaseManager: JobLeaseManager,
    @Inject private val backgroundScope: BackgroundScope
) {
    private val logger = loggerForClass()

    @Scheduled(fixedDelay = "15m")
    fun clean() {
        backgroundScope.launch {
            jobLeaseManager.withLease(CLEAN_EXPIRED_AUDIT_EVENTS) {
                val count = auditEventCleaner.clean()
                if (count > 0) {
                    logger.debug { "Cleaned $count expired security events." }
                }
            }
        }
    }
}
