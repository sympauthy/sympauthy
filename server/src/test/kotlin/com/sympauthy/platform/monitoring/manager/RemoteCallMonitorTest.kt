package com.sympauthy.platform.monitoring.manager

import com.sympauthy.config.model.CircuitBreakerConfig
import com.sympauthy.config.model.CircuitBreakersConfig
import com.sympauthy.platform.monitoring.manager.RemoteCallMonitor.Companion.REMOTE_CALL_DURATION
import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.Outcome
import com.sympauthy.platform.monitoring.model.RefusedCallException
import com.sympauthy.platform.monitoring.telemetry.manager.InMemoryMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.attributes
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.time.Duration
import java.time.Instant

class RemoteCallMonitorTest {

    private val metrics = InMemoryMetrics()

    private val conditionMonitor = ConditionMonitor()

    private val remoteCallMonitor = RemoteCallMonitor(conditionMonitor, metrics.openTelemetry)

    @Test
    fun `observe - Reports a success when the block returns`() = runTest {
        conditionMonitor.reportFailure(Condition.Provider("google"))

        val result = remoteCallMonitor.observe(Condition.Provider("google"), "token", { Outcome.Success }) { "answer" }

        assertEquals("answer", result)
        // The success started the quiet period, which a failure would have reset.
        conditionMonitor.endQuietPeriods(Instant.now().plus(ConditionMonitor.QUIET_PERIOD))
        assertFalse(conditionMonitor.isDegraded(Condition.Provider("google")))
    }

    @Test
    fun `observe - Reports a failure the judge says is an error, and rethrows it`() = runTest {
        val failure = IOException("Connection refused")

        val thrown = assertThrows<IOException> {
            remoteCallMonitor.observe(Condition.Provider("google"), "token", { Outcome.Error("connection") }) {
                throw failure
            }
        }

        assertSame(failure, thrown)
        assertTrue(conditionMonitor.isDegraded(Condition.Provider("google")))
    }

    @Test
    fun `observe - Counts a failure the judge says was refused as the condition's answer`() = runTest {
        conditionMonitor.reportFailure(Condition.Provider("google"))

        assertThrows<IllegalStateException> {
            remoteCallMonitor.observe(Condition.Provider("google"), "token", { Outcome.Refused("400") }) {
                error("invalid_grant")
            }
        }

        // The refusal started the quiet period, which a failure would have reset.
        conditionMonitor.endQuietPeriods(Instant.now().plus(ConditionMonitor.QUIET_PERIOD))
        assertFalse(conditionMonitor.isDegraded(Condition.Provider("google")))
    }

    @Test
    fun `observe - Times the call under the condition it was made to, with how it ended`() = runTest {
        assertThrows<IllegalStateException> {
            remoteCallMonitor.observe(Condition.AuthorizationWebhook("app"), "authorize", { Outcome.Error("401") }) {
                error("unauthorized")
            }
        }

        assertTrue(conditionMonitor.isDegraded(Condition.AuthorizationWebhook("app")))
        assertEquals(
            1,
            metrics.count(
                REMOTE_CALL_DURATION,
                attributes(
                    "condition" to "webhook:app",
                    "operation" to "authorize",
                    "outcome" to "error",
                    "error.type" to "401"
                )
            )
        )
    }

    @Test
    fun `observe - Fails a call that timed out while its caller is still active, whatever the judge says`() =
        runTest {
            assertThrows<TimeoutCancellationException> {
                remoteCallMonitor.observe(Condition.Provider("google"), "token", { Outcome.Refused("400") }) {
                    withTimeout(1) { awaitCancellation() }
                }
            }

            assertTrue(conditionMonitor.isDegraded(Condition.Provider("google")))
        }

    @Test
    fun `observe - Ends the call where the block throws an Error`() = runTest {
        assertThrows<StackOverflowError> {
            remoteCallMonitor.observe(Condition.Provider("google"), "token", { Outcome.Error("crash") }) {
                throw StackOverflowError()
            }
        }

        assertTrue(conditionMonitor.isDegraded(Condition.Provider("google")))
    }

    @Test
    fun `observe - Reports what the result judge says of a returned failure`() = runTest {
        val failure = IOException("502")

        val result = remoteCallMonitor.observe(
            Condition.AuthorizationWebhook("app"), "authorize", { Outcome.Success },
            { _: String -> RemoteCallMonitor.Verdict(Outcome.Error("502"), failure) }
        ) { "failed" }

        assertEquals("failed", result)
        assertTrue(conditionMonitor.isDegraded(Condition.AuthorizationWebhook("app")))
    }

    @Test
    fun `observeBlocking - Reports a failure the judge says is an error, and rethrows it`() {
        val failure = IOException("Connection refused")

        val thrown = assertThrows<IOException> {
            remoteCallMonitor.observeBlocking(Condition.Provider("google"), "jwks", { Outcome.Error("connection") }) {
                throw failure
            }
        }

        assertSame(failure, thrown)
        assertTrue(conditionMonitor.isDegraded(Condition.Provider("google")))
    }

    @Test
    fun `observe - Records a call the breaker refused as rejected, without running the block`() =
        runTest {
            val breaker = ConditionMonitor(
                CircuitBreakerConfig(failureThreshold = 1, openDuration = Duration.ofSeconds(30)).let {
                    CircuitBreakersConfig(database = it, providers = it, authorizationWebhooks = it)
                }
            )
            val monitor = RemoteCallMonitor(breaker, metrics.openTelemetry)
            val google = Condition.Provider("google")
            assertThrows<IOException> {
                monitor.observe(google, "token", { Outcome.Error("connection") }) { throw IOException("refused") }
            }
            var called = false

            assertThrows<RefusedCallException> {
                monitor.observe(google, "token", { Outcome.Error("connection") }) { called = true }
            }

            assertFalse(called)
            assertEquals(
                1,
                metrics.count(
                    REMOTE_CALL_DURATION,
                    attributes("condition" to "provider:google", "operation" to "token", "outcome" to "rejected")
                )
            )
        }
}
