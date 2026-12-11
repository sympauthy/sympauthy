package com.sympauthy.business.audit

import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.queue.DeliveryAttempt
import com.sympauthy.platform.queue.QueueItem
import com.sympauthy.platform.queue.QueueItemDeliverer
import com.sympauthy.platform.telemetry.AuditRecord
import com.sympauthy.platform.telemetry.AuditRecordExporter
import io.opentelemetry.api.logs.Severity
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import java.time.ZoneOffset

/**
 * Delivers the recorded events queued for the collector, each exported alone as one log record through
 * [AuditRecordExporter], as `docs/design/audit.md` has it.
 *
 * **The collector is offered as a destination only while telemetry exports logs**, and attempted only once the SDK
 * has built the exporter the record's is copied from. The items queued before the export was turned off, or while a
 * value kept the exporter from being built, wait and are given up only as they expire.
 *
 * **An export that fails is retried until the item expires**, at `audit.retention`: the exporter has reported the
 * failure to the collector's condition already, and every answer of the collector is the SDK's to read.
 */
@Singleton
class AuditDeliverer(
    @Inject private val auditRecordExporter: AuditRecordExporter,
    @Inject private val queuedAuditEventMapper: QueuedAuditEventMapper
) : QueueItemDeliverer {

    private val logger = loggerForClass()

    override val destinations: Set<String>
        get() = if (auditRecordExporter.isExportOn) setOf(DESTINATION) else emptySet()

    override val kinds: Set<String> = setOf(KIND)

    /**
     * Nobody waits on a page for an event to reach a SIEM, so a poll takes it.
     */
    override val attemptsOnNudge: Boolean = false

    /**
     * Whether [destination] is the collector, offered or not: an item queued before the export was turned off is
     * still polled for, so that it is given up as it expires.
     */
    override fun owns(destination: String): Boolean = destination == DESTINATION

    override fun isAttempting(destination: String): Boolean = auditRecordExporter.isExporting

    /**
     * Export the event [item] carries as one log record, delivered where the collector took it and retried where it
     * did not. One that cannot be read is given up as this server's own failure.
     */
    override suspend fun attempt(item: QueueItem): DeliveryAttempt {
        val record = try {
            readItem(item)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.warn(failure) { "Gave up security event ${item.id}: it could not be read." }
            return DeliveryAttempt.Failed(failure.toOutcome())
        }
        return if (auditRecordExporter.export(record)) DeliveryAttempt.Delivered else DeliveryAttempt.Retry
    }

    private fun readItem(item: QueueItem): AuditRecord {
        require(item.kind == KIND) { "No item of kind ${item.kind} is delivered to the collector by this build." }
        val queued = queuedAuditEventMapper.toQueuedAuditEvent(item.payload)
        return AuditRecord(
            eventName = queued.eventName,
            severity = if (queued.failed) Severity.WARN else Severity.INFO,
            timestamp = queued.time.toInstant(ZoneOffset.UTC),
            body = queued.event,
            trace = queued.trace
        )
    }

    companion object {
        /**
         * The destination an event is queued for: the deployment's collector.
         */
        const val DESTINATION = "collector"

        /**
         * The kind an event is queued and counted under.
         */
        const val KIND = "audit"
    }
}
