package com.sympauthy.platform.telemetry

import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionMonitor
import io.micronaut.context.annotation.Requires
import io.micronaut.tracing.opentelemetry.OpenTelemetryBuilderCustomizer
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdkBuilder
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Reports every export the SDK is configured with to [Condition.Collector], as `docs/design/telemetry.md` says, and
 * hands the log exporter the SDK builds to [AuditRecordExporter], which copies it to export the record of security
 * events through.
 *
 * The SDK's own report of a failed export is silenced in `logback.xml`, since the condition states the outage
 * once.
 */
@Singleton
@Requires(property = TELEMETRY_ENABLED, notEquals = "false")
class TelemetryExportCustomizer(
    @Inject private val conditionMonitor: ConditionMonitor,
    @Inject private val auditRecordExporter: AuditRecordExporter
) : OpenTelemetryBuilderCustomizer {

    override fun configure(builder: AutoConfiguredOpenTelemetrySdkBuilder) {
        val report = CollectorReport(conditionMonitor)
        builder.addSpanExporterCustomizer { exporter, _ -> CollectorReportingSpanExporter(exporter, report) }
        builder.addLogRecordExporterCustomizer { exporter, _ ->
            auditRecordExporter.install(exporter, report)
            CollectorReportingLogRecordExporter(exporter, report)
        }
        builder.addMetricExporterCustomizer { exporter, _ -> CollectorReportingMetricExporter(exporter, report) }
    }
}
