package com.sympauthy.it

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest
import io.opentelemetry.proto.common.v1.AnyValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.testcontainers.Testcontainers
import java.io.InputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPInputStream

/**
 * An OpenTelemetry collector on this machine, reachable from the containers started in it, taking every OTLP export
 * over HTTP and keeping the log records of the record of security events: those of the instrumentation scope
 * [AUDIT_SCOPE], each as an [AuditLogRecord]. Every other signal is taken and dropped.
 *
 * While [isDown] is set, it answers every export `503` and keeps nothing, as a collector that cannot take it.
 */
class MockCollector : AutoCloseable {

    private val server: HttpServer = HttpServer.create(InetSocketAddress(0), 0)

    private val received = CopyOnWriteArrayList<AuditLogRecord>()

    @Volatile
    var isDown: Boolean = false

    init {
        server.createContext("/") { exchange -> exchange.use(::answer) }
        server.start()
        Testcontainers.exposeHostPorts(server.address.port)
    }

    /** The audit log records taken so far, in the order they arrived. */
    val records: List<AuditLogRecord>
        get() = received.toList()

    /**
     * The records taken after the first [since] that [about] holds of, once there are as many as [expected] names,
     * asserting that their event names are [expected] in any order. A record taken twice is counted once, since the
     * export is at least once and a SIEM drops a duplicate by its `metadata.uid`.
     *
     * A record [expected] does not name fails the assertion only where it arrived before the last expected one, so a
     * scenario proving a request records nothing makes it before a request whose record it expects.
     */
    fun awaitRecords(
        expected: List<String>,
        since: Int = 0,
        about: (AuditLogRecord) -> Boolean = { true },
    ): List<AuditLogRecord> {
        val deadline = System.nanoTime() + AWAIT_LIMIT.toNanos()
        var taken = emptyList<AuditLogRecord>()
        while (taken.size < expected.size && System.nanoTime() < deadline) {
            Thread.sleep(AWAIT_INTERVAL.toMillis())
            taken = records.drop(since).filter(about).distinctBy { it["metadata.uid"] }
        }
        assertEquals(
            expected.sorted(),
            taken.map { it.eventName }.sorted(),
            "the records taken within $AWAIT_LIMIT: $taken",
        )
        return taken
    }

    /**
     * The configuration exporting every signal of the server to this collector, and polling the queue every second
     * and retrying within two, so that an event arrives within seconds of its change and again soon after an outage.
     */
    fun config(): Map<String, Any> = mapOf(
        "micronaut" to mapOf("otel" to mapOf("enabled" to true)),
        "otel" to mapOf(
            "exporter" to mapOf(
                "otlp" to mapOf("endpoint" to "http://host.testcontainers.internal:${server.address.port}"),
            ),
        ),
        "advanced" to mapOf(
            "queue" to mapOf(
                "poll-interval" to "1s",
                "retry" to mapOf("first-delay" to "1s", "max-delay" to "2s"),
            ),
        ),
    )

    private fun answer(exchange: HttpExchange) {
        val body = exchange.requestBody.decoded(exchange.requestHeaders.getFirst("Content-Encoding")).readAllBytes()
        if (isDown) {
            exchange.sendResponseHeaders(503, -1)
            return
        }
        if (exchange.requestURI.path == LOGS_PATH) {
            received += auditRecordsOf(ExportLogsServiceRequest.parseFrom(body))
        }
        exchange.responseHeaders.add("Content-Type", "application/x-protobuf")
        exchange.sendResponseHeaders(200, -1)
    }

    private fun InputStream.decoded(encoding: String?): InputStream =
        if (encoding.equals("gzip", ignoreCase = true)) GZIPInputStream(this) else this

    private fun auditRecordsOf(request: ExportLogsServiceRequest): List<AuditLogRecord> =
        request.resourceLogsList
            .flatMap { it.scopeLogsList }
            .filter { it.scope.name == AUDIT_SCOPE }
            .flatMap { it.logRecordsList }
            .map { record ->
                AuditLogRecord(
                    eventName = record.eventName,
                    traceId = record.traceId.toByteArray().toHex(),
                    spanId = record.spanId.toByteArray().toHex(),
                    body = record.body.toPlain() as? Map<*, *> ?: emptyMap<String, Any?>(),
                )
            }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** This value as the plain map, list or scalar it holds. */
    private fun AnyValue.toPlain(): Any? = when (valueCase) {
        AnyValue.ValueCase.STRING_VALUE -> stringValue
        AnyValue.ValueCase.BOOL_VALUE -> boolValue
        AnyValue.ValueCase.INT_VALUE -> intValue
        AnyValue.ValueCase.DOUBLE_VALUE -> doubleValue
        AnyValue.ValueCase.ARRAY_VALUE -> arrayValue.valuesList.map { it.toPlain() }
        AnyValue.ValueCase.KVLIST_VALUE -> kvlistValue.valuesList.associate { it.key to it.value.toPlain() }
        AnyValue.ValueCase.BYTES_VALUE -> bytesValue.toByteArray()
        else -> null
    }

    override fun close() {
        server.stop(0)
    }

    companion object {
        /** The instrumentation scope the server exports the record of security events under. */
        const val AUDIT_SCOPE = "com.sympauthy.audit"

        private const val LOGS_PATH = "/v1/logs"
    }
}

/**
 * One log record the server exported under [MockCollector.AUDIT_SCOPE]: its event name, the trace and span it
 * carries in hexadecimal — empty where it carries none — and its body, the OCSF event, as a tree of maps, lists
 * and scalars. An integer in the body is a [Long].
 */
data class AuditLogRecord(
    val eventName: String,
    val traceId: String,
    val spanId: String,
    val body: Map<*, *>,
) {

    /** The member of [body] at [path], its names joined by dots, or null where there is none. */
    operator fun get(path: String): Any? =
        path.split('.').fold<String, Any?>(body) { node, name -> (node as? Map<*, *>)?.get(name) }

    companion object {
        const val LOGON = "ocsf.authentication.logon"
        const val LOGOFF = "ocsf.authentication.logoff"
        const val CREATE_USER = "ocsf.user_management.create"
        const val UPDATE_USER = "ocsf.user_management.update"
        const val ENABLE_MFA_FACTORS = "ocsf.user_management.enable_mfa_factors"
        const val ASSIGN_PRIVILEGES = "ocsf.user_management.assign_privileges"
        const val REMOVE_PRIVILEGES = "ocsf.user_management.remove_privileges"
    }
}
