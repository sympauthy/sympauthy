package com.sympauthy.platform.telemetry

import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.api.common.KeyValue
import io.opentelemetry.api.logs.Severity
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.sdk.logs.export.LogRecordExporter
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import io.opentelemetry.api.common.Value as OtelValue

class AuditRecordExporterTest {

    private fun exporter(telemetryEnabled: Boolean = true, logsExporters: List<String> = listOf("otlp")) =
        AuditRecordExporter(telemetryEnabled, logsExporters)

    private val trace = SpanReference(traceId = "0af7651916cd43dd8448eb211c80319c", spanId = "b7ad6b7169203331")

    private fun record(body: String = """{"class_uid":3002}""", trace: SpanReference? = this.trace) = AuditRecord(
        eventName = "ocsf.authentication.logon",
        severity = Severity.WARN,
        timestamp = Instant.ofEpochSecond(1_796_981_400L, 123_000_000L),
        body = ObjectMapper.getDefault().readValue(body, JsonNode::class.java)!!,
        trace = trace
    )

    @Test
    fun `isExportOn - Answer whether telemetry exports logs over OTLP`() {
        assertTrue(exporter().isExportOn)
        assertTrue(exporter(logsExporters = listOf("console", " otlp")).isExportOn)
        assertFalse(exporter(logsExporters = listOf("none")).isExportOn)
        assertFalse(exporter(telemetryEnabled = false).isExportOn)
    }

    @Test
    fun `toLogRecordData - Export the event under the audit scope, its name, severity and time`() {
        val data = exporter().toLogRecordData(record())

        assertEquals("com.sympauthy.audit", data.instrumentationScopeInfo.name)
        assertEquals("ocsf.authentication.logon", data.eventName)
        assertEquals(Severity.WARN, data.severity)
        assertEquals(1_796_981_400_123_000_000L, data.timestampEpochNanos)
        assertEquals(data.timestampEpochNanos, data.observedTimestampEpochNanos)
    }

    @Test
    fun `toLogRecordData - Carry the event as a structured body`() {
        val body = """{"user":{"uid":"a","has_mfa":true},"privileges":["openid"],"class_uid":3002,"score":0.5}"""

        val data = exporter().toLogRecordData(record(body = body))

        assertEquals(
            OtelValue.of(
                KeyValue.of(
                    "user",
                    OtelValue.of(KeyValue.of("uid", OtelValue.of("a")), KeyValue.of("has_mfa", OtelValue.of(true)))
                ),
                KeyValue.of("privileges", OtelValue.of(listOf<OtelValue<*>>(OtelValue.of("openid")))),
                KeyValue.of("class_uid", OtelValue.of(3002L)),
                KeyValue.of("score", OtelValue.of(0.5))
            ),
            data.bodyValue
        )
    }

    @Test
    fun `toLogRecordData - Export the event under the trace of the request it came from`() {
        val data = exporter().toLogRecordData(record())

        assertEquals(trace.traceId, data.spanContext.traceId)
        assertEquals(trace.spanId, data.spanContext.spanId)
    }

    @Test
    fun `toLogRecordData - Export an event no request lay behind under no trace`() {
        val data = exporter().toLogRecordData(record(trace = null))

        assertEquals(SpanContext.getInvalid(), data.spanContext)
    }

    @Test
    fun `export - Answer false where no exporter was copied`() = runTest {
        val exporter = exporter()

        assertFalse(exporter.isExporting)
        assertFalse(exporter.export(record()))
    }

    @Test
    fun `install - Copy no exporter that is not OTLP's`() {
        val exporter = exporter()

        exporter.install(mockk<LogRecordExporter>(), CollectorReport(mockk()))

        assertFalse(exporter.isExporting)
    }

    @Test
    fun `export - Report a failed export to the collector's condition as losing nothing`() = runTest {
        val conditionMonitor = mockk<ConditionMonitor>(relaxed = true)
        val exporter = exporter()
        val unreachable = OtlpHttpLogRecordExporter.builder()
            .setEndpoint("http://127.0.0.1:1/v1/logs")
            .setTimeout(Duration.ofSeconds(5))
            .setRetryPolicy(null)
            .build()

        exporter.install(unreachable, CollectorReport(conditionMonitor))

        assertTrue(exporter.isExporting)
        assertFalse(exporter.export(record()))
        verify { conditionMonitor.reportFailures(Condition.Collector, 1, any(), any(), emptyMap()) }
    }

    @Test
    fun `export - Answer false where the export throws, an Error included`() = runTest {
        val conditionMonitor = mockk<ConditionMonitor>(relaxed = true)
        val exporter = exporter()
        val throwing = mockk<OtlpHttpLogRecordExporter> {
            every { export(any()) } throws NoClassDefFoundError("io/opentelemetry/exporter/sender")
        }

        exporter.install(otlpCopying(throwing), CollectorReport(conditionMonitor))

        assertFalse(exporter.export(record()))
        verify { conditionMonitor.reportFailures(Condition.Collector, 1, any(), any(), emptyMap()) }
    }

    @Test
    fun `install - Shut down the copy installed before`() {
        val first = mockk<OtlpHttpLogRecordExporter>(relaxed = true)
        val exporter = exporter()

        exporter.install(otlpCopying(first), CollectorReport(mockk()))
        exporter.install(otlpCopying(mockk(relaxed = true)), CollectorReport(mockk()))

        verify { first.shutdown() }
    }

    @Test
    fun `close - Shut down the copy installed`() {
        val copy = mockk<OtlpHttpLogRecordExporter>(relaxed = true)
        val exporter = exporter()
        exporter.install(otlpCopying(copy), CollectorReport(mockk()))

        exporter.close()

        verify { copy.shutdown() }
        assertFalse(exporter.isExporting)
    }

    /** An OTLP exporter whose copy is [copy]. */
    private fun otlpCopying(copy: OtlpHttpLogRecordExporter): OtlpHttpLogRecordExporter = mockk {
        every { toBuilder().build() } returns copy
    }
}
