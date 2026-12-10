package com.sympauthy.platform.health

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sympauthy.config.advanced.CircuitBreakerConfig
import com.sympauthy.config.advanced.CircuitBreakersConfig
import com.sympauthy.platform.log.Logger
import io.r2dbc.spi.R2dbcBadGrammarException
import io.r2dbc.spi.R2dbcNonTransientResourceException
import io.r2dbc.spi.R2dbcPermissionDeniedException
import io.r2dbc.spi.R2dbcTimeoutException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Duration
import java.time.Instant

class ConditionMonitorTest {

    private val conditionMonitor = ConditionMonitor()

    private val written = ListAppender<ILoggingEvent>()

    private val logger = LoggerFactory.getLogger(ConditionMonitor::class.java) as ch.qos.logback.classic.Logger

    private val start = Instant.parse("2026-10-26T12:00:00Z")

    @BeforeEach
    fun attach() {
        written.start()
        logger.addAppender(written)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(written)
    }

    private fun linesAt(level: Level) = written.list.filter { it.level == level }

    @Test
    fun `reportFailure - Degrades the condition and writes one ERROR however many failures follow`() {
        val failure = IOException("Connection refused")
        repeat(100) { conditionMonitor.reportFailure(Condition.Database, failure, start.plusSeconds(it.toLong())) }

        val errors = linesAt(Level.ERROR)
        assertEquals(1, errors.size)
        assertTrue(errors.single().formattedMessage.startsWith("The database is failing"))
        assertSame(failure, (errors.single().throwableProxy as ch.qos.logback.classic.spi.ThrowableProxy).throwable)
        assertEquals(listOf(DegradedCondition(Condition.Database, start)), conditionMonitor.listDegraded())
    }

    @Test
    fun `reportSuccess - Leaves an operational condition operational and writes nothing`() {
        conditionMonitor.reportSuccess(Condition.Mail, start)

        assertFalse(conditionMonitor.isDegraded(Condition.Mail))
        assertTrue(written.list.isEmpty())
    }

    @Test
    fun `endQuietPeriods - Recovers a condition a quiet period after a success, saying what it absorbed`() {
        conditionMonitor.reportFailure(Condition.Mail, null, start)
        conditionMonitor.reportFailure(Condition.Mail, null, start.plusSeconds(10))
        conditionMonitor.reportSuccess(Condition.Mail, start.plusSeconds(20))

        conditionMonitor.endQuietPeriods(start.plusSeconds(49))
        assertTrue(conditionMonitor.isDegraded(Condition.Mail))

        conditionMonitor.endQuietPeriods(start.plusSeconds(50))
        assertFalse(conditionMonitor.isDegraded(Condition.Mail))
        assertEquals(
            "The mail sender recovered after 50s degraded, having absorbed 2 failures.",
            linesAt(Level.INFO).single().formattedMessage
        )
    }

    @Test
    fun `endQuietPeriods - Does not recover a condition that failed again during its quiet period`() {
        conditionMonitor.reportFailure(Condition.Mail, null, start)
        conditionMonitor.reportSuccess(Condition.Mail, start.plusSeconds(1))
        conditionMonitor.reportFailure(Condition.Mail, null, start.plusSeconds(2))

        conditionMonitor.endQuietPeriods(start.plusSeconds(60))

        assertTrue(conditionMonitor.isDegraded(Condition.Mail))
        assertTrue(linesAt(Level.INFO).isEmpty())
    }

    @Test
    fun `endQuietPeriods - Starts the quiet period on the first success after a failure, not the last`() {
        conditionMonitor.reportFailure(Condition.Mail, null, start)
        conditionMonitor.reportSuccess(Condition.Mail, start.plusSeconds(1))
        conditionMonitor.reportSuccess(Condition.Mail, start.plusSeconds(20))

        conditionMonitor.endQuietPeriods(start.plusSeconds(31))

        assertFalse(conditionMonitor.isDegraded(Condition.Mail))
    }

    @Test
    fun `reportFailure - Writes the ERROR again once a recovered condition fails`() {
        conditionMonitor.reportFailure(Condition.Mail, null, start)
        conditionMonitor.reportSuccess(Condition.Mail, start)
        conditionMonitor.endQuietPeriods(start.plusSeconds(30))
        conditionMonitor.reportFailure(Condition.Mail, null, start.plusSeconds(31))

        assertEquals(2, linesAt(Level.ERROR).size)
        assertEquals(listOf(DegradedCondition(Condition.Mail, start.plusSeconds(31))), conditionMonitor.listDegraded())
    }

    @Test
    fun `reportFailures - Words the console's failures as the lines it dropped`() {
        conditionMonitor.reportFailures(Condition.Console, 120, null, start)
        conditionMonitor.reportSuccess(Condition.Console, start.plusSeconds(1))
        conditionMonitor.endQuietPeriods(start.plusSeconds(31))

        assertEquals(
            "The console's queue recovered after 31s degraded, having dropped 120 lines.",
            linesAt(Level.INFO).single().formattedMessage
        )
    }

    @Test
    fun `reportFailures - Sums what the failures lost, and says it in the recovery line`() {
        listOf(Condition.Collector.SPAN to 512L, Condition.Collector.SPAN to 88L, Condition.Collector.LOG_RECORD to 1L)
            .forEach { lost -> conditionMonitor.reportFailures(Condition.Collector, 1, null, start, mapOf(lost)) }
        conditionMonitor.reportSuccess(Condition.Collector, start.plusSeconds(1))
        conditionMonitor.endQuietPeriods(start.plusSeconds(31))

        assertEquals(
            "The telemetry collector recovered after 31s degraded, having failed 3 exports and lost 600 spans and " +
                "1 log record.",
            linesAt(Level.INFO).single().formattedMessage
        )
    }

    @Test
    fun `absorb - Degrades the database for a connection lost under a query, and answers true`() {
        val lost = IllegalStateException("query failed", R2dbcNonTransientResourceException("Connection closed"))

        assertTrue(conditionMonitor.absorb(lost, start))

        assertTrue(conditionMonitor.isDegraded(Condition.Database))
        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `absorb - Recognises refused credentials as the database failing`() {
        assertTrue(conditionMonitor.absorb(R2dbcPermissionDeniedException("password authentication failed"), start))
    }

    @Test
    fun `absorb - Writes nothing more for a database already degraded`() {
        conditionMonitor.reportFailure(Condition.Database, null, start)

        assertTrue(conditionMonitor.absorb(R2dbcTimeoutException("timeout"), start.plusSeconds(1)))

        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `absorb - Answers true for a failure a condition was reported with, or one it caused, writing nothing`() {
        val failure = IOException("Connection refused")
        conditionMonitor.reportFailure(Condition.Mail, failure, start)

        assertTrue(conditionMonitor.absorb(failure, start.plusSeconds(1)))
        assertTrue(conditionMonitor.absorb(IllegalStateException("send failed", failure), start.plusSeconds(1)))

        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `absorb - Answers false for a query that failed on a working connection`() {
        assertFalse(conditionMonitor.absorb(R2dbcBadGrammarException("syntax error"), start))

        assertFalse(conditionMonitor.isDegraded(Condition.Database))
    }

    @Test
    fun `listObserved - Names every condition that answered or failed, with whether it is degraded`() {
        conditionMonitor.reportSuccess(Condition.Mail, start)
        conditionMonitor.reportFailure(Condition.Database, null, start)

        assertEquals(mapOf(Condition.Mail to false, Condition.Database to true), conditionMonitor.listObserved())
    }

    private val breaker = ConditionMonitor(
        CircuitBreakerConfig(failureThreshold = 3, openDuration = Duration.ofSeconds(30)).let {
            CircuitBreakersConfig(database = it, providers = it, receivers = it)
        }
    )

    private fun ConditionMonitor.fail(condition: Condition, at: Instant) =
        reportCallFailure(admit(condition, at), IOException("Connection refused"), at)

    private fun ConditionMonitor.answer(condition: Condition, at: Instant) =
        reportCallAnswered(admit(condition, at), at)

    @Test
    fun `admit - Lets every call through while fewer failures than the threshold came in a row`() {
        breaker.fail(Condition.Database, start)
        breaker.fail(Condition.Database, start)

        breaker.admit(Condition.Database, start)

        assertEquals(listOf(DegradedCondition(Condition.Database, start)), breaker.listDegraded())
        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `admit - Refuses every call once the threshold of failures came in a row, until the open duration passed`() {
        repeat(3) { breaker.fail(Condition.Database, start) }

        val refused = assertThrows<RefusedCallException> { breaker.admit(Condition.Database, start.plusSeconds(10)) }

        assertEquals(Duration.ofSeconds(20), refused.retryAfter)
        assertEquals(20, refused.retryAfterSeconds)
        assertEquals(listOf(DegradedCondition(Condition.Database, start, isOpen = true)), breaker.listDegraded())
        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `admit - Never opens a condition with no breaker`() {
        repeat(10) { breaker.fail(Condition.Mail, start) }

        breaker.admit(Condition.Mail, start)

        assertEquals(listOf(DegradedCondition(Condition.Mail, start)), breaker.listDegraded())
    }

    @Test
    fun `admit - Lets one test call through once the open duration passed, refusing the rest until it ends`() {
        repeat(3) { breaker.fail(Condition.Provider("google"), start) }

        val test = breaker.admit(Condition.Provider("google"), start.plusSeconds(30))
        val refused = assertThrows<RefusedCallException> {
            breaker.admit(Condition.Provider("google"), start.plusSeconds(31))
        }

        assertEquals(1, refused.retryAfterSeconds)
        breaker.reportCallAnswered(test, start.plusSeconds(32))
        breaker.admit(Condition.Provider("google"), start.plusSeconds(33))
        assertEquals(listOf(DegradedCondition(Condition.Provider("google"), start)), breaker.listDegraded())
    }

    @Test
    fun `isRefusing - Answers what admit would, from the breaker opening to the test call ending, moving nothing`() {
        val receiver = Condition.Receiver("backend")
        repeat(2) { breaker.fail(receiver, start) }
        assertFalse(breaker.isRefusing(receiver, start))

        breaker.fail(receiver, start)

        assertTrue(breaker.isRefusing(receiver, start.plusSeconds(29)))
        assertFalse(breaker.isRefusing(receiver, start.plusSeconds(30)))
        val test = breaker.admit(receiver, start.plusSeconds(30))
        assertTrue(breaker.isRefusing(receiver, start.plusSeconds(31)))
        breaker.reportCallAnswered(test, start.plusSeconds(32))
        assertFalse(breaker.isRefusing(receiver, start.plusSeconds(33)))
    }

    @Test
    fun `isRefusing - Never refuses a condition with no breaker`() {
        repeat(10) { breaker.fail(Condition.Mail, start) }

        assertFalse(breaker.isRefusing(Condition.Mail, start))
    }

    @Test
    fun `reportCallFailure - Opens the breaker again for another open duration when the test call fails`() {
        repeat(3) { breaker.fail(Condition.Database, start) }

        breaker.fail(Condition.Database, start.plusSeconds(30))

        val refused = assertThrows<RefusedCallException> { breaker.admit(Condition.Database, start.plusSeconds(40)) }
        assertEquals(Duration.ofSeconds(20), refused.retryAfter)
    }

    @Test
    fun `reportCallAnswered - Ends a run of failures, so failing one call in two never opens the breaker`() {
        repeat(50) {
            breaker.fail(Condition.Database, start)
            breaker.answer(Condition.Database, start)
        }

        breaker.admit(Condition.Database, start)

        assertEquals(1, linesAt(Level.ERROR).size)
    }

    @Test
    fun `reportCallFailure - Leaves the breaker where it is for a call let through before it opened`() {
        val before = breaker.admit(Condition.Database, start)
        repeat(3) { breaker.fail(Condition.Database, start) }
        breaker.answer(Condition.Database, start.plusSeconds(30))

        breaker.reportCallFailure(before, IOException("Connection reset"), start.plusSeconds(31))
        breaker.fail(Condition.Database, start.plusSeconds(32))
        breaker.fail(Condition.Database, start.plusSeconds(33))

        breaker.admit(Condition.Database, start.plusSeconds(34))
        breaker.endQuietPeriods(start.plusSeconds(34))
        assertTrue(breaker.isDegraded(Condition.Database))
    }

    @Test
    fun `abandonCall - Hands the test to the next call when what made the test call was cancelled`() {
        repeat(3) { breaker.fail(Condition.Database, start) }
        val test = breaker.admit(Condition.Database, start.plusSeconds(30))

        breaker.abandonCall(test)

        breaker.admit(Condition.Database, start.plusSeconds(31))
    }

    @Test
    fun `admit - Hands the test to the next call once the test call went unreported for an open duration`() {
        repeat(3) { breaker.fail(Condition.Database, start) }
        breaker.admit(Condition.Database, start.plusSeconds(30))

        assertThrows<RefusedCallException> { breaker.admit(Condition.Database, start.plusSeconds(59)) }
        val replacing = breaker.admit(Condition.Database, start.plusSeconds(60))

        breaker.reportCallAnswered(replacing, start.plusSeconds(61))
        breaker.admit(Condition.Database, start.plusSeconds(62))
    }

    @Test
    fun `reportCallAnswered - Moves nothing when the test call it ends was replaced`() {
        repeat(3) { breaker.fail(Condition.Database, start) }
        val replaced = breaker.admit(Condition.Database, start.plusSeconds(30))
        breaker.admit(Condition.Database, start.plusSeconds(60))

        breaker.reportCallAnswered(replaced, start.plusSeconds(61))

        assertThrows<RefusedCallException> { breaker.admit(Condition.Database, start.plusSeconds(62)) }
    }

    @Test
    fun `endQuietPeriods - Recovers a breaker closed by its test call, counting no refused call as a failure`() {
        repeat(3) { breaker.fail(Condition.Database, start) }
        repeat(5) { assertThrows<RefusedCallException> { breaker.admit(Condition.Database, start.plusSeconds(1)) } }
        breaker.answer(Condition.Database, start.plusSeconds(30))

        breaker.endQuietPeriods(start.plusSeconds(60))

        assertFalse(breaker.isDegraded(Condition.Database))
        assertEquals(
            "The database recovered after 1m degraded, having absorbed 3 failures.",
            linesAt(Level.INFO).single().formattedMessage
        )
    }

    @Test
    fun `absorb - Answers true for a call a breaker refused, counting nothing`() {
        val refused = RefusedCallException(Condition.Database, Duration.ofSeconds(1))

        assertTrue(conditionMonitor.absorb(IllegalStateException("query failed", refused), start))

        assertFalse(conditionMonitor.isDegraded(Condition.Database))
    }
}
