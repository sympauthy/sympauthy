package com.sympauthy.business.audit

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.platform.telemetry.SpanReference
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime

class QueuedAuditEventMapperTest {

    private val mapper = QueuedAuditEventMapper(ObjectMapper.getDefault())

    private val queued = QueuedAuditEvent(
        eventName = "ocsf.authentication.logon",
        failed = true,
        time = LocalDateTime.of(2026, 12, 11, 9, 30, 15),
        event = ObjectMapper.getDefault().readValue(
            """{"class_uid":3002,"status":"Failure","privileges":["openid"],"is_mfa":false}""",
            JsonNode::class.java
        )!!,
        trace = SpanReference(traceId = "0af7651916cd43dd8448eb211c80319c", spanId = "b7ad6b7169203331")
    )

    @Test
    fun `toQueuedAuditEvent - Reads back the event its payload was written from`() {
        assertEquals(queued, mapper.toQueuedAuditEvent(mapper.toPayload(queued)))
    }

    @Test
    fun `toQueuedAuditEvent - Reads back an event written outside a request with no trace`() {
        val untraced = queued.copy(trace = null)

        assertEquals(untraced, mapper.toQueuedAuditEvent(mapper.toPayload(untraced)))
    }

    @Test
    fun `toQueuedAuditEvent - Refuses a payload that does not read as a queued event`() {
        val exception = assertThrows<BusinessException> { mapper.toQueuedAuditEvent("not json") }

        assertEquals("mapper.queued_audit_event.invalid_property", exception.detailsId)
        assertEquals("payload", exception.values["property"])
    }
}
