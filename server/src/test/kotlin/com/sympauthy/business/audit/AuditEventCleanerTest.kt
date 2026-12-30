package com.sympauthy.business.audit

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sympauthy.config.audit.DisabledAuditConfig
import com.sympauthy.data.audit.AuditEventRepository
import com.sympauthy.platform.telemetry.JobMetrics
import io.mockk.coVerify
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory

@ExtendWith(MockKExtension::class)
class AuditEventCleanerTest {

    private val jobMetrics = JobMetrics(OpenTelemetry.noop())

    private val auditEventRepository = mockk<AuditEventRepository>()

    /**
     * Configuration is read once, so a run after the first that did not parse has nothing new to say, and a line
     * written every fifteen minutes buries what else the log holds.
     */
    @Test
    fun `clean - Say once that it did not run, not at every run`() = runTest {
        val cleaner = AuditEventCleaner(auditEventRepository, DisabledAuditConfig(emptyList()), jobMetrics)
        val written = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(AuditEventCleaner::class.java) as Logger
        logger.addAppender(written)
        try {
            assertEquals(0, cleaner.clean())
            assertEquals(0, cleaner.clean())
        } finally {
            logger.detachAppender(written)
        }

        assertEquals(1, written.list.count { it.level == Level.WARN })
        coVerify(exactly = 0) { auditEventRepository.claimExpiredIds(any(), any()) }
    }
}
