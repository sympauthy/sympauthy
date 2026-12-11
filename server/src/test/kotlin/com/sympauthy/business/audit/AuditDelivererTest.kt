package com.sympauthy.business.audit

import com.sympauthy.platform.queue.DeliveryAttempt
import com.sympauthy.platform.queue.QueueItem
import com.sympauthy.platform.telemetry.AuditRecord
import com.sympauthy.platform.telemetry.AuditRecordExporter
import com.sympauthy.platform.telemetry.SpanReference
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.logs.Severity
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.*

@ExtendWith(MockKExtension::class)
class AuditDelivererTest {

    private val auditRecordExporter = mockk<AuditRecordExporter>()

    private val queuedAuditEventMapper = QueuedAuditEventMapper(ObjectMapper.getDefault())

    private val deliverer = AuditDeliverer(auditRecordExporter, queuedAuditEventMapper)

    private val time = LocalDateTime.of(2026, 12, 11, 9, 30)

    private val document = ObjectMapper.getDefault().readValue("""{"class_uid":3002}""", JsonNode::class.java)!!

    private val trace = SpanReference(traceId = "0af7651916cd43dd8448eb211c80319c", spanId = "b7ad6b7169203331")

    private fun item(failed: Boolean = false, payload: String? = null) = QueueItem(
        id = UUID.randomUUID(),
        destination = AuditDeliverer.DESTINATION,
        kind = AuditDeliverer.KIND,
        payload = payload ?: queuedAuditEventMapper.toPayload(
            QueuedAuditEvent(
                eventName = "ocsf.authentication.logon",
                failed = failed,
                time = time,
                event = document,
                trace = trace
            )
        ),
        creationDate = time,
        expirationDate = time.plusDays(400),
        attemptCount = 0
    )

    @Test
    fun `destinations - Offer the collector while telemetry exports logs`() {
        every { auditRecordExporter.isExportOn } returns true

        assertEquals(setOf("collector"), deliverer.destinations)
    }

    @Test
    fun `destinations - Offer nothing while telemetry exports no logs`() {
        every { auditRecordExporter.isExportOn } returns false

        assertEquals(emptySet<String>(), deliverer.destinations)
    }

    @Test
    fun `owns - Own the collector whether it is offered or not`() {
        assertTrue(deliverer.owns("collector"))
        assertFalse(deliverer.owns("mail"))
    }

    @Test
    fun `isAttempting - Attempt only once an exporter was copied`() {
        every { auditRecordExporter.isExporting } returnsMany listOf(false, true)

        assertFalse(deliverer.isAttempting("collector"))
        assertTrue(deliverer.isAttempting("collector"))
    }

    @Test
    fun `attempt - Deliver an event the collector took, exported as the record it queued`() = runTest {
        coEvery {
            auditRecordExporter.export(
                AuditRecord(
                    eventName = "ocsf.authentication.logon",
                    severity = Severity.INFO,
                    timestamp = time.toInstant(ZoneOffset.UTC),
                    body = document,
                    trace = trace
                )
            )
        } returns true

        assertEquals(DeliveryAttempt.Delivered, deliverer.attempt(item()))
    }

    @Test
    fun `attempt - Export a failed event as a warning`() = runTest {
        coEvery { auditRecordExporter.export(match { it.severity == Severity.WARN }) } returns true

        assertEquals(DeliveryAttempt.Delivered, deliverer.attempt(item(failed = true)))
    }

    @Test
    fun `attempt - Retry an event the collector did not take`() = runTest {
        coEvery { auditRecordExporter.export(any()) } returns false

        assertEquals(DeliveryAttempt.Retry, deliverer.attempt(item()))
    }

    @Test
    fun `attempt - Give up an event that cannot be read, exporting nothing`() = runTest {
        val attempt = deliverer.attempt(item(payload = "not json"))

        assertInstanceOf(DeliveryAttempt.Failed::class.java, attempt)
        coVerify(exactly = 0) { auditRecordExporter.export(any()) }
    }
}
