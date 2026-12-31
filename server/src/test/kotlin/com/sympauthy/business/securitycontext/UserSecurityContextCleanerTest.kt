package com.sympauthy.business.securitycontext

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sympauthy.config.advanced.DisabledAdvancedConfig
import com.sympauthy.config.advanced.SecurityContextConfig
import com.sympauthy.config.advanced.SecurityContextGeoConfig
import com.sympauthy.config.advanced.SecurityContextIpConfig
import com.sympauthy.config.advanced.advancedConfigOf
import com.sympauthy.config.advanced.noNamedGeoHeaders
import com.sympauthy.data.securitycontext.UserSecurityContextEntity
import com.sympauthy.data.securitycontext.UserSecurityContextRepository
import com.sympauthy.platform.telemetry.JobMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * The sweep, and the two things about it that are decisions rather than mechanics: that the cutoff comes
 * from the clock at the moment it runs, and that one run takes bounded batches rather than one statement.
 */
@ExtendWith(MockKExtension::class)
class UserSecurityContextCleanerTest {

    private val jobMetrics = JobMetrics(OpenTelemetry.noop())

    private val contextRepository = mockk<UserSecurityContextRepository>(relaxed = true)

    private val written = ListAppender<ILoggingEvent>()

    private val logger = LoggerFactory.getLogger(UserSecurityContextCleaner::class.java) as Logger

    @BeforeEach
    fun attach() {
        written.start()
        logger.addAppender(written)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(written)
    }

    @Test
    fun `clean - Delete what was last seen before the retention`() = runTest {
        val cleaner = cleanerOf(Duration.ofDays(180))
        val batch = rows(1)
        coEvery { contextRepository.claimExpired(any(), any()) } returnsMany listOf(batch, emptyList())
        coEvery { contextRepository.deleteByIdInAndLastSeenDateLessThan(any(), any()) } returns 1

        assertEquals(1, cleaner.clean())
    }

    @Test
    fun `clean - Take the cutoff from the retention and the clock`() = runTest {
        val cleaner = cleanerOf(Duration.ofDays(30))
        val cutoff = slot<LocalDateTime>()
        coEvery { contextRepository.claimExpired(capture(cutoff), any()) } returns emptyList()

        cleaner.clean()

        val expected = LocalDateTime.now().minusDays(30)
        assertTrue(
            Duration.between(cutoff.captured, expected).abs() < Duration.ofMinutes(1),
            "The cutoff was ${cutoff.captured}, which is not thirty days back from now."
        )
    }

    /**
     * A retention is the only thing that says what expired means, so guessing one would delete somebody's
     * history on a number no operator chose.
     */
    @Test
    fun `clean - Touch nothing where the configuration did not parse`() = runTest {
        val cleaner = UserSecurityContextCleaner(contextRepository, DisabledAdvancedConfig(emptyList()), jobMetrics)

        assertEquals(0, cleaner.clean())

        coVerify(exactly = 0) { contextRepository.claimExpired(any(), any()) }
    }

    @Test
    fun `clean - Say once that it did not run, not at every run`() = runTest {
        val cleaner = UserSecurityContextCleaner(contextRepository, DisabledAdvancedConfig(emptyList()), jobMetrics)

        cleaner.clean()
        cleaner.clean()

        val warning = written.list.single { it.level == Level.WARN }
        assertTrue(warning.formattedMessage.startsWith("Not deleting expired security contexts"))
    }

    @Test
    fun `clean - Come back for another batch while a run took everything it asked for`() = runTest {
        val cleaner = cleanerOf(Duration.ofDays(180))
        val full = slot<Int>()
        coEvery { contextRepository.claimExpired(any(), capture(full)) } returnsMany
            listOf(rows(BATCH_SIZE), rows(2), emptyList())
        coEvery { contextRepository.deleteByIdInAndLastSeenDateLessThan(any(), any()) } returnsMany
            listOf(BATCH_SIZE, 2)

        assertEquals(BATCH_SIZE + 2, cleaner.clean())

        coVerify(exactly = 2) { contextRepository.claimExpired(any(), any()) }
    }

    @Test
    fun `clean - Stop where a batch came back short of what it asked for`() = runTest {
        val cleaner = cleanerOf(Duration.ofDays(180))
        coEvery { contextRepository.claimExpired(any(), any()) } returns rows(3)
        coEvery { contextRepository.deleteByIdInAndLastSeenDateLessThan(any(), any()) } returns 3

        cleaner.clean()

        coVerify(exactly = 1) { contextRepository.claimExpired(any(), any()) }
    }

    /**
     * A place somebody signed in from again between the claim and the delete survives it, so a run may
     * remove fewer rows than it took — which is not the end of the table and not a reason to stop.
     */
    @Test
    fun `clean - Count what it removed rather than what it claimed`() = runTest {
        val cleaner = cleanerOf(Duration.ofDays(180))
        coEvery { contextRepository.claimExpired(any(), any()) } returns rows(5)
        coEvery { contextRepository.deleteByIdInAndLastSeenDateLessThan(any(), any()) } returns 4

        assertEquals(4, cleaner.clean())
    }

    private fun cleanerOf(retention: Duration) = UserSecurityContextCleaner(
        contextRepository,
        advancedConfigOf(
            securityContext = SecurityContextConfig(
                ip = SecurityContextIpConfig(provider = null, header = null),
                geo = SecurityContextGeoConfig(false, emptyList(), noNamedGeoHeaders()),
                knownUserRetention = retention
            )
        ),
        jobMetrics
    )

    private fun rows(count: Int) = List(count) {
        UserSecurityContextEntity(
            userId = UUID.randomUUID(),
            fingerprint = "e".repeat(64),
            ip = "203.0.113.7",
            userAgent = null,
            firstSeenDate = LocalDateTime.now().minusDays(300),
            lastSeenDate = LocalDateTime.now().minusDays(300)
        ).also { it.id = UUID.randomUUID() }
    }

    private companion object {

        /** What the cleaner asks for, named here because a full batch is what makes it come back. */
        const val BATCH_SIZE = 1_000
    }
}
