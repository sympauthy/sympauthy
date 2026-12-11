package com.sympauthy.business.audit

import com.sympauthy.platform.telemetry.SpanReference
import io.micronaut.json.tree.JsonNode
import java.time.LocalDateTime

/**
 * A recorded event queued for the collector: its OCSF document [event], the [eventName], whether it [failed] and
 * its [time], which its log record is exported under, and the [trace] of the request it came from.
 *
 * It holds the event itself rather than its id, so that its export never depends on the record still holding it:
 * the retention job may delete the event first where a deployment lowers `audit.retention`.
 */
data class QueuedAuditEvent(
    val eventName: String,
    val failed: Boolean,
    val time: LocalDateTime,
    val event: JsonNode,
    val trace: SpanReference?
)
