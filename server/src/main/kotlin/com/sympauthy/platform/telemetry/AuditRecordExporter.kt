package com.sympauthy.platform.telemetry

import io.micronaut.context.annotation.Value
import io.micronaut.json.tree.JsonNode
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.KeyValue
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.common.InstrumentationScopeInfo
import io.opentelemetry.sdk.logs.data.Body
import io.opentelemetry.sdk.logs.data.LogRecordData
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import io.opentelemetry.sdk.resources.Resource
import jakarta.annotation.PreDestroy
import jakarta.inject.Singleton
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import io.opentelemetry.api.common.Value as OtelValue

/**
 * Sends the record of security events to the collector, one log record per export, over an OTLP exporter of its own
 * rather than through the SDK's log pipeline, whose queue drops a record under pressure. `docs/design/audit.md` says
 * what each record carries and why.
 *
 * **Its exporter is a copy of the one the SDK builds for its own logs**, made as the SDK builds that one, so it
 * reaches the same collector with the same endpoint, headers, timeout, compression, certificates and retries. Where
 * the SDK builds no OTLP log exporter — telemetry off, `otel.logs.exporter` not naming `otlp`, or a value keeping
 * it from building one — none is copied, and nothing is exported.
 *
 * **Each export is reported to the collector's condition as its own signal**, through the [CollectorReport] the
 * SDK's exporters report to, and counts nothing lost when it fails: the item it carried is retried.
 */
@Singleton
class AuditRecordExporter(
    @param:Value("\${$TELEMETRY_ENABLED:true}") private val telemetryEnabled: Boolean,
    @param:Value("\${otel.logs.exporter:otlp}") private val logsExporters: List<String>
) {

    @Volatile
    private var installed: Installed? = null

    @Volatile
    private var resource: Resource = Resource.getDefault()

    /**
     * Whether the configuration has telemetry export logs over OTLP: an event is queued for the collector only while
     * it does, whether or not the SDK managed to build its exporter.
     */
    val isExportOn: Boolean
        get() = telemetryEnabled && logsExporters.any { it.trim() == OTLP }

    /**
     * Whether a record can be exported now: an exporter was copied from the SDK's.
     */
    val isExporting: Boolean
        get() = installed != null

    /**
     * Copy [sdkExporter], the log exporter the SDK built, where it is one of OTLP's, and report each export through
     * [report]. Any other exporter is not copied. A copy installed before is shut down, since nothing exports
     * through it any more.
     */
    internal fun install(sdkExporter: LogRecordExporter, report: CollectorReport) {
        val copy = when (sdkExporter) {
            is OtlpHttpLogRecordExporter -> sdkExporter.toBuilder().build()
            is OtlpGrpcLogRecordExporter -> sdkExporter.toBuilder().build()
            else -> return
        }
        installed?.exporter?.shutdown()
        installed = Installed(copy, report)
    }

    /**
     * Shut the copied exporter down with the server: it holds a sender of its own, which the SDK's shutdown does not
     * reach.
     */
    @PreDestroy
    fun close() {
        installed?.exporter?.shutdown()
        installed = null
    }

    /**
     * Use [resource], the one the SDK built, as every record's: it names the service and the instance exporting it.
     */
    internal fun useResource(resource: Resource) {
        this.resource = resource
    }

    /**
     * Export [record] alone, and answer whether the collector took it. False also where nothing is installed, and
     * where the export threw, an `Error` included: [CollectorReport] has reported that throw to the collector's
     * condition already.
     */
    suspend fun export(record: AuditRecord): Boolean {
        val (exporter, report) = installed ?: return false
        val data = toLogRecordData(record)
        val result = try {
            report.export(CollectorReport.Signal.AUDIT, emptyMap()) { exporter.export(listOf(data)) }
        } catch (_: Throwable) {
            return false
        }
        return result.await()
    }

    internal fun toLogRecordData(record: AuditRecord): LogRecordData {
        val timestamp = record.timestamp.let { TimeUnit.SECONDS.toNanos(it.epochSecond) + it.nano }
        val spanContext = record.trace
            ?.let { SpanContext.create(it.traceId, it.spanId, TraceFlags.getDefault(), TraceState.getDefault()) }
            ?.takeIf(SpanContext::isValid)
            ?: SpanContext.getInvalid()
        return AuditLogRecordData(
            resource = resource,
            timestampEpochNanos = timestamp,
            spanContext = spanContext,
            severity = record.severity,
            eventName = record.eventName,
            body = toValue(record.body)
        )
    }

    /**
     * [node] as the structured value a log record's body carries.
     */
    private fun toValue(node: JsonNode): OtelValue<*> = when {
        node.isObject -> OtelValue.of(
            *node.entries().map { (key, value) -> KeyValue.of(key, toValue(value)) }.toTypedArray()
        )
        node.isArray -> OtelValue.of(node.values().map(::toValue))
        node.isBoolean -> OtelValue.of(node.booleanValue)
        node.isNumber -> node.numberValue.let {
            if (it is Double || it is Float) OtelValue.of(it.toDouble()) else OtelValue.of(it.toLong())
        }
        node.isString -> OtelValue.of(node.stringValue)
        else -> OtelValue.empty()
    }

    private suspend fun CompletableResultCode.await(): Boolean = suspendCancellableCoroutine { continuation ->
        whenComplete { continuation.resume(isSuccess) }
    }

    private data class Installed(
        val exporter: LogRecordExporter,
        val report: CollectorReport
    )

    companion object {
        /**
         * The instrumentation scope every record is exported under, which a collector routes on to send the record
         * apart from the operational logs.
         */
        val SCOPE: InstrumentationScopeInfo = InstrumentationScopeInfo.create("com.sympauthy.audit")

        private const val OTLP = "otlp"
    }
}

/**
 * A recorded security event, as a log record exports it: under [eventName], at [severity], timestamped [timestamp],
 * with the JSON document [body] as its structured body, under the [trace] of the request it came from where there
 * was one.
 */
data class AuditRecord(
    val eventName: String,
    val severity: Severity,
    val timestamp: Instant,
    val body: JsonNode,
    val trace: SpanReference?
)

/**
 * The log record an [AuditRecord] is exported as. Its observed time is its time, since the server observed the event
 * as it wrote it.
 */
@Suppress("LongParameterList")
private class AuditLogRecordData(
    private val resource: Resource,
    private val timestampEpochNanos: Long,
    private val spanContext: SpanContext,
    private val severity: Severity,
    private val eventName: String,
    private val body: OtelValue<*>
) : LogRecordData {
    override fun getResource(): Resource = resource
    override fun getInstrumentationScopeInfo(): InstrumentationScopeInfo = AuditRecordExporter.SCOPE
    override fun getTimestampEpochNanos(): Long = timestampEpochNanos
    override fun getObservedTimestampEpochNanos(): Long = timestampEpochNanos
    override fun getSpanContext(): SpanContext = spanContext
    override fun getSeverity(): Severity = severity
    override fun getSeverityText(): String = severity.name

    @Deprecated("Superseded by getBodyValue", ReplaceWith("getBodyValue()"))
    override fun getBody(): Body = Body.string(body.asString())
    override fun getBodyValue(): OtelValue<*> = body
    override fun getAttributes(): Attributes = Attributes.empty()
    override fun getTotalAttributeCount(): Int = 0
    override fun getEventName(): String = eventName
}
