package com.sympauthy.config.audit

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import java.time.Duration

class AuditConfigFactoryTest {

    private fun factory() = AuditConfigFactory(AuditConfigParser(ConfigParser()), AuditConfigValidator())

    private fun properties(retention: String?): AuditConfigurationProperties = mockk {
        every { this@mockk.retention } returns retention
    }

    /** The key and the message of every error [config] holds. */
    private fun errorsOf(config: AuditConfig): List<Pair<String, String>> =
        (config as DisabledAuditConfig).configurationErrors!!
            .map { (it as ConfigurationException).key to it.messageId }

    @Test
    fun `providesAuditConfig - Keep the retention a valid duration names`() {
        val result = factory().providesAuditConfig(properties("400d"))

        assertEquals(EnabledAuditConfig(retention = Duration.ofDays(400)), result)
    }

    @Test
    fun `providesAuditConfig - Refuse a missing retention`() {
        val result = factory().providesAuditConfig(properties(null))

        assertInstanceOf(DisabledAuditConfig::class.java, result)
        assertEquals(listOf("audit.retention" to "config.missing"), errorsOf(result))
    }

    @Test
    fun `providesAuditConfig - Refuse a retention that is no duration`() {
        val result = factory().providesAuditConfig(properties("a year"))

        assertInstanceOf(DisabledAuditConfig::class.java, result)
        assertEquals(listOf("audit.retention" to "config.invalid_duration"), errorsOf(result))
    }

    @Test
    fun `providesAuditConfig - Refuse a retention that is not positive`() {
        val result = factory().providesAuditConfig(properties("0s"))

        assertInstanceOf(DisabledAuditConfig::class.java, result)
        assertEquals(listOf("audit.retention" to "config.duration.not_positive"), errorsOf(result))
    }
}
