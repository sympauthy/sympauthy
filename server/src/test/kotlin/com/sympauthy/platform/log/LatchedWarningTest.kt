package com.sympauthy.platform.log

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

class LatchedWarningTest {

    private val written = ListAppender<ILoggingEvent>()

    private val delegate = LoggerFactory.getLogger(LatchedWarningTest::class.java) as ch.qos.logback.classic.Logger

    private val warning = LatchedWarning(Logger(delegate))

    @BeforeEach
    fun attach() {
        written.start()
        delegate.addAppender(written)
    }

    @AfterEach
    fun detach() {
        delegate.detachAppender(written)
    }

    @Test
    fun `warn - Write the first warning and none after it`() {
        warning.warn { "first" }
        warning.warn { "second" }

        assertEquals(listOf("first"), written.list.map { it.formattedMessage })
        assertEquals(Level.WARN, written.list.single().level)
    }

    @Test
    fun `clear - Let the next warning be written`() {
        warning.warn { "first" }
        warning.clear()
        warning.warn { "again" }

        assertEquals(listOf("first", "again"), written.list.map { it.formattedMessage })
    }
}
