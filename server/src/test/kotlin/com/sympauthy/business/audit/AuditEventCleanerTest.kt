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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory

@ExtendWith(MockKExtension::class)
class AuditEventCleanerTest {

    private val jobMetrics = JobMetrics(OpenTelemetry.noop())

    private val auditEventRepository = mockk<AuditEventRepository>()

    private val written = ListAppender<ILoggingEvent>()

    private val logger = LoggerFactory.getLogger(AuditEventCleaner::class.java) as Logger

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
    fun `clean - Say once that it did not run, not at every run`() = runTest {
        val cleaner = AuditEventCleaner(auditEventRepository, DisabledAuditConfig(emptyList()), jobMetrics)

        assertEquals(0, cleaner.clean())
        assertEquals(0, cleaner.clean())

        val warning = written.list.single { it.level == Level.WARN }
        assertTrue(warning.formattedMessage.startsWith("Not deleting expired security events"))
        coVerify(exactly = 0) { auditEventRepository.claimExpiredIds(any(), any()) }
    }
}
