package com.sympauthy.config.audit

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.audit.AuditConfigurationProperties.Companion.AUDIT_KEY
import jakarta.inject.Singleton
import java.time.Duration

data class ParsedAuditConfig(
    val retention: Duration?
)

@Singleton
class AuditConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: AuditConfigurationProperties
    ): ParsedAuditConfig {
        val retention = ctx.parse {
            parser.getDurationOrThrow(properties, "$AUDIT_KEY.retention", AuditConfigurationProperties::retention)
        }
        return ParsedAuditConfig(
            retention = retention
        )
    }
}
