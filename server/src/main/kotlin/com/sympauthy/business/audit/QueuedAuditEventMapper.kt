package com.sympauthy.business.audit

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.platform.telemetry.SpanReference
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.io.IOException
import java.time.LocalDateTime

@Singleton
class QueuedAuditEventMapper(
    @Inject private val objectMapper: ObjectMapper
) {

    /**
     * The payload a queue item carrying [queued] is written with, its event embedded as the document it is.
     */
    fun toPayload(queued: QueuedAuditEvent): String = objectMapper.writeValueAsString(
        Payload(
            eventName = queued.eventName,
            failed = queued.failed,
            time = queued.time,
            event = objectMapper.readValue(queued.event, JsonNode::class.java) ?: JsonNode.nullNode(),
            traceId = queued.trace?.traceId,
            spanId = queued.trace?.spanId
        )
    )

    /**
     * The event [payload] carries.
     *
     * Throws `mapper.queued_audit_event.invalid_property`, internal, where it does not read as one.
     */
    fun toQueuedAuditEvent(payload: String): QueuedAuditEvent {
        val read = try {
            objectMapper.readValue(payload, Payload::class.java)
        } catch (failure: IOException) {
            throw invalidProperty("payload", failure)
        } ?: throw invalidProperty("payload")
        return QueuedAuditEvent(
            eventName = read.eventName,
            failed = read.failed,
            time = read.time,
            event = objectMapper.writeValueAsString(read.event),
            trace = SpanReference.ofOrNull(read.traceId, read.spanId)
        )
    }

    private fun invalidProperty(invalidProperty: String, cause: Throwable? = null): BusinessException =
        internalBusinessExceptionOf(
            detailsId = "mapper.queued_audit_event.invalid_property",
            throwable = cause,
            values = arrayOf("property" to invalidProperty)
        )

    /**
     * The JSON document a queued event's payload is.
     */
    @Serdeable
    internal data class Payload(
        val eventName: String,
        val failed: Boolean,
        val time: LocalDateTime,
        val event: JsonNode,
        val traceId: String?,
        val spanId: String?
    )
}
