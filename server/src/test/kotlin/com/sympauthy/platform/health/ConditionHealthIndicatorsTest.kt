package com.sympauthy.platform.health

import com.sympauthy.config.advanced.CircuitBreakerConfig
import com.sympauthy.config.advanced.CircuitBreakersConfig
import io.micronaut.health.HealthStatus
import io.micronaut.management.health.indicator.HealthResult
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.reflect.full.primaryConstructor

class ConditionHealthIndicatorsTest {

    private val conditionMonitor = ConditionMonitor(
        CircuitBreakerConfig(failureThreshold = 1, openDuration = Duration.ofSeconds(30)).let {
            CircuitBreakersConfig(database = it, providers = it, receivers = it)
        }
    )

    private val since = Instant.parse("2026-10-26T12:00:00Z")

    private fun declaring(vararg conditions: Condition) = listOf(
        object : ConditionDeclarer {
            override suspend fun listDeclared() = conditions.toList()
        }
    )

    private suspend fun ConditionHealthIndicator.read(): HealthResult? = result.awaitFirstOrNull()

    @Test
    fun `getResult - Be up with its impact while the database answers, whether or not it was called`() = runTest {
        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(HealthStatus.UP, result?.status)
        assertEquals(mapOf("impact" to "requests"), result?.details)
    }

    @Test
    fun `getResult - Be degraded without the failure while the database fails, its breaker closed`() = runTest {
        conditionMonitor.reportFailure(Condition.Database, IllegalStateException("db.internal:5432"), since)

        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.DEGRADED, result?.status)
        assertEquals(mapOf("impact" to "requests", "degraded-since" to "2026-10-26T12:00:00Z"), result?.details)
    }

    @Test
    fun `getResult - Be unavailable while the database's breaker is open`() = runTest {
        conditionMonitor.reportCallFailure(conditionMonitor.admit(Condition.Database, since), null, since)

        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.UNAVAILABLE, result?.status)
    }

    @Test
    fun `getResult - Do not publish while nothing declares a dependency of its kind`() = runTest {
        assertNull(ProvidersHealthIndicator(conditionMonitor, declaring(Condition.Mail)).read())
    }

    @Test
    fun `getResult - Be degraded but never unavailable while a provider's breaker is open`() = runTest {
        val google = Condition.Provider("google")
        conditionMonitor.reportCallFailure(conditionMonitor.admit(google, since), null, since)

        val result = ProvidersHealthIndicator(conditionMonitor, declaring(google)).read()

        assertEquals(ConditionHealthIndicator.DEGRADED, result?.status)
        assertEquals(
            mapOf("impact" to "feature", "google" to mapOf("degraded-since" to "2026-10-26T12:00:00Z")),
            result?.details
        )
    }

    @Test
    fun `getResult - List a provider and a receiver sharing an id under their own indicator`() = runTest {
        conditionMonitor.reportFailure(Condition.Receiver("google"), null, since)

        val providers = ProvidersHealthIndicator(conditionMonitor, declaring(Condition.Provider("google"))).read()
        val receivers = ReceiversHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(HealthStatus.UP, providers?.status)
        assertEquals(ConditionHealthIndicator.DEGRADED, receivers?.status)
    }

    @Test
    fun `getResult - List a degraded receiver by its id under receivers`() = runTest {
        conditionMonitor.reportFailure(Condition.Receiver("backend"), null, since)

        val result = ReceiversHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals("receivers", result?.name)
        assertEquals(
            mapOf("impact" to "feature", "backend" to mapOf("degraded-since" to "2026-10-26T12:00:00Z")),
            result?.details
        )
    }

    @Test
    fun `getResult - Say an outage of the collector or the console cuts nothing`() = runTest {
        conditionMonitor.reportFailure(Condition.Collector, null, since)

        val collector = CollectorHealthIndicator(conditionMonitor, emptyList()).read()
        val console = ConsoleHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.DEGRADED, collector?.status)
        assertEquals("none", (collector?.details as Map<*, *>)["impact"])
        assertEquals(mapOf("impact" to "none"), console?.details)
    }

    @Test
    fun `getResult - Keep its impact where a degraded dependency is named after it`() = runTest {
        val impact = Condition.Provider("impact")
        conditionMonitor.reportFailure(impact, null, since)

        val result = ProvidersHealthIndicator(conditionMonitor, declaring(impact)).read()

        assertEquals("feature", (result?.details as Map<*, *>)["impact"])
    }

    @Test
    fun `getResult - Ask the declarers once what they declare`() = runTest {
        var asked = 0
        val declarer = object : ConditionDeclarer {
            override suspend fun listDeclared(): List<Condition> {
                asked++
                return listOf(Condition.Mail)
            }
        }
        val indicator = MailHealthIndicator(conditionMonitor, listOf(declarer))

        repeat(3) { indicator.read() }

        assertEquals(1, asked)
    }

    @Test
    fun `Every kind of condition is published by exactly one indicator`() {
        val indicators = listOf(
            DatabaseHealthIndicator(conditionMonitor, emptyList()),
            ConsoleHealthIndicator(conditionMonitor, emptyList()),
            MailHealthIndicator(conditionMonitor, emptyList()),
            CollectorHealthIndicator(conditionMonitor, emptyList()),
            ProvidersHealthIndicator(conditionMonitor, emptyList()),
            ReceiversHealthIndicator(conditionMonitor, emptyList()),
            BrandImagesHealthIndicator(conditionMonitor, emptyList()),
            CertificateHealthIndicator(conditionMonitor, emptyList())
        )

        Condition::class.sealedSubclasses.forEach { kind ->
            val condition = kind.objectInstance ?: kind.primaryConstructor!!.call("id")
            assertEquals(1, indicators.count { it.publishes(condition) }, "the indicators publishing $kind")
        }
    }

    @Test
    fun `UNAVAILABLE - Rank above DEGRADED and below DOWN`() {
        val statuses = listOf(
            HealthStatus.DOWN,
            ConditionHealthIndicator.UNAVAILABLE,
            ConditionHealthIndicator.DEGRADED,
            HealthStatus.UNKNOWN,
            HealthStatus.UP
        )

        assertEquals(
            listOf(
                HealthStatus.UP,
                HealthStatus.UNKNOWN,
                ConditionHealthIndicator.DEGRADED,
                ConditionHealthIndicator.UNAVAILABLE,
                HealthStatus.DOWN
            ),
            statuses.sorted()
        )
    }
}
