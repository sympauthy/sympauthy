package com.sympauthy.platform.monitoring

import com.sympauthy.config.model.CircuitBreakerConfig
import com.sympauthy.config.model.CircuitBreakersConfig
import com.sympauthy.platform.monitoring.manager.ConditionDeclarer
import com.sympauthy.platform.monitoring.manager.ConditionMonitor
import com.sympauthy.platform.monitoring.model.Condition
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
            CircuitBreakersConfig(database = it, providers = it, authorizationWebhooks = it)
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
    fun `getResult - Is up with its impact while the database answers, whether or not it was called`() = runTest {
        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(HealthStatus.UP, result?.status)
        assertEquals(mapOf("impact" to "requests"), result?.details)
    }

    @Test
    fun `getResult - Is degraded without the failure while the database fails, its breaker closed`() = runTest {
        conditionMonitor.reportFailure(Condition.Database, IllegalStateException("db.internal:5432"), since)

        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.DEGRADED, result?.status)
        assertEquals(mapOf("impact" to "requests", "degraded-since" to "2026-10-26T12:00:00Z"), result?.details)
    }

    @Test
    fun `getResult - Is unavailable while the database's breaker is open`() = runTest {
        conditionMonitor.reportCallFailure(conditionMonitor.admit(Condition.Database, since), null, since)

        val result = DatabaseHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.UNAVAILABLE, result?.status)
    }

    @Test
    fun `getResult - Is not published while nothing declares a dependency of its kind`() = runTest {
        assertNull(ProvidersHealthIndicator(conditionMonitor, declaring(Condition.Mail)).read())
    }

    @Test
    fun `getResult - Is degraded but never unavailable while a provider's breaker is open`() = runTest {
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
    fun `getResult - Lists a provider and a client sharing an id under their own indicator`() = runTest {
        conditionMonitor.reportFailure(Condition.AuthorizationWebhook("google"), null, since)

        val providers = ProvidersHealthIndicator(conditionMonitor, declaring(Condition.Provider("google"))).read()
        val webhooks = AuthorizationWebhooksHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(HealthStatus.UP, providers?.status)
        assertEquals(ConditionHealthIndicator.DEGRADED, webhooks?.status)
    }

    @Test
    fun `getResult - Says an outage of the collector or the console cuts nothing`() = runTest {
        conditionMonitor.reportFailure(Condition.Collector, null, since)

        val collector = CollectorHealthIndicator(conditionMonitor, emptyList()).read()
        val console = ConsoleHealthIndicator(conditionMonitor, emptyList()).read()

        assertEquals(ConditionHealthIndicator.DEGRADED, collector?.status)
        assertEquals("none", (collector?.details as Map<*, *>)["impact"])
        assertEquals(mapOf("impact" to "none"), console?.details)
    }

    @Test
    fun `getResult - Keeps its impact where a degraded dependency is named after it`() = runTest {
        val impact = Condition.Provider("impact")
        conditionMonitor.reportFailure(impact, null, since)

        val result = ProvidersHealthIndicator(conditionMonitor, declaring(impact)).read()

        assertEquals("feature", (result?.details as Map<*, *>)["impact"])
    }

    @Test
    fun `getResult - Asks the declarers once what they declare`() = runTest {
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
            AuthorizationWebhooksHealthIndicator(conditionMonitor, emptyList()),
            BrandImagesHealthIndicator(conditionMonitor, emptyList())
        )

        Condition::class.sealedSubclasses.forEach { kind ->
            val condition = kind.objectInstance ?: kind.primaryConstructor!!.call("id")
            assertEquals(1, indicators.count { it.publishes(condition) }, "the indicators publishing $kind")
        }
    }

    @Test
    fun `UNAVAILABLE - Ranks above DEGRADED and below DOWN`() {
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
