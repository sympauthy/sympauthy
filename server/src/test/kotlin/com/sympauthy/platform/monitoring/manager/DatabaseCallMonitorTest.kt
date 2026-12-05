package com.sympauthy.platform.monitoring.manager

import com.sympauthy.config.model.CircuitBreakerConfig
import com.sympauthy.config.model.CircuitBreakersConfig
import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.RefusedCallException
import com.sympauthy.platform.monitoring.telemetry.DatabaseCallTracingListener
import com.sympauthy.platform.monitoring.telemetry.QueriedDatabase
import com.sympauthy.platform.monitoring.telemetry.databaseCallInstrumenter
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import io.r2dbc.proxy.ProxyConnectionFactory
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.proxy.listener.ProxyExecutionListener
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.R2dbcBadGrammarException
import io.r2dbc.spi.R2dbcNonTransientResourceException
import io.r2dbc.spi.Result
import io.r2dbc.spi.Statement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.time.Duration
import java.time.Instant

class DatabaseCallMonitorTest {

    private val conditionMonitor = ConditionMonitor(
        CircuitBreakerConfig(failureThreshold = 1, openDuration = Duration.ofSeconds(30)).let {
            CircuitBreakersConfig(database = it, providers = it, authorizationWebhooks = it)
        }
    )

    private val databaseCallMonitor = DatabaseCallMonitor(conditionMonitor)

    private val h2 = ConnectionFactories.get("r2dbc:h2:mem:///database-call-monitor-test")

    private fun ConnectionFactory.query(sql: String) {
        Flux.usingWhen(
            databaseCallMonitor.connect(databaseCallMonitor.proxy(this)),
            { connection: Connection ->
                Flux.from(connection.createStatement(sql).execute()).flatMap(Result::getRowsUpdated)
            },
            Connection::close
        ).blockLast()
    }

    @Test
    fun `proxy - Rides a factory already proxied rather than putting it behind a second proxy`() {
        val tracing = object : ProxyExecutionListener {}
        val proxied = ProxyConnectionFactory.builder(h2).listener(tracing).build()

        val monitored = databaseCallMonitor.proxy(proxied)
        databaseCallMonitor.proxy(proxied)

        assertSame(proxied, monitored)
        assertEquals(2, (proxied as ProxyConfigHolder).proxyConfig.listeners.listeners.size)
    }

    @Test
    fun `connect - Reports a connection released without a failure as the database answering`() {
        conditionMonitor.reportFailure(Condition.Database)

        h2.query("SELECT 1")

        conditionMonitor.endQuietPeriods(Instant.now().plus(ConditionMonitor.QUIET_PERIOD))
        assertFalse(conditionMonitor.isDegraded(Condition.Database))
    }

    @Test
    fun `connect - Holds a statement's own failure as the database answering`() {
        assertThrows<R2dbcBadGrammarException> { h2.query("SELEKT 1") }

        assertFalse(conditionMonitor.isDegraded(Condition.Database))
    }

    @Test
    fun `connect - Fails the call on a connection lost mid-query, and refuses the next without obtaining one`() {
        val statement = mockk<Statement> {
            every { execute() } returns Flux.error(R2dbcNonTransientResourceException("connection reset"))
        }
        val connection = mockk<Connection> {
            every { createStatement(any()) } returns statement
            every { close() } returns Mono.empty()
        }
        val delegate = mockk<ConnectionFactory> {
            every { create() } returns Mono.just(connection)
        }

        assertThrows<R2dbcNonTransientResourceException> { delegate.query("SELECT 1") }
        val refused = assertThrows<RefusedCallException> { delegate.query("SELECT 1") }

        assertEquals(Condition.Database, refused.condition)
        verify(exactly = 1) { delegate.create() }
    }

    @Test
    fun `connect - Fails the call and refuses the next on a factory the tracing proxy already holds`() {
        val statement = mockk<Statement> {
            every { execute() } returns Flux.error(R2dbcNonTransientResourceException("connection reset"))
        }
        val connection = mockk<Connection> {
            every { createStatement(any()) } returns statement
            every { close() } returns Mono.empty()
        }
        val delegate = mockk<ConnectionFactory> {
            every { create() } returns Mono.just(connection)
        }
        val tracing = ProxyConnectionFactory.builder(delegate)
            .listener(
                DatabaseCallTracingListener(
                    databaseCallInstrumenter(OpenTelemetry.noop()),
                    QueriedDatabase("h2database", "sympauthy", null, null)
                )
            )
            .build()

        assertSame(tracing, databaseCallMonitor.proxy(tracing))
        assertThrows<R2dbcNonTransientResourceException> { tracing.query("SELECT 1") }
        val refused = assertThrows<RefusedCallException> { tracing.query("SELECT 1") }

        assertEquals(Condition.Database, refused.condition)
        verify(exactly = 1) { delegate.create() }
    }

    @Test
    fun `connect - Fails the call on a connection that cannot be obtained`() {
        val delegate = mockk<ConnectionFactory> {
            every { create() } returns Mono.error(R2dbcNonTransientResourceException("connection refused"))
        }

        assertThrows<R2dbcNonTransientResourceException> { delegate.query("SELECT 1") }

        assertThrows<RefusedCallException> { delegate.query("SELECT 1") }
    }
}
