package com.sympauthy.config.audit

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.audit.AuditConfigurationProperties.Companion.AUDIT_KEY
import com.sympauthy.config.validatePositiveDuration
import jakarta.inject.Singleton
import java.time.Duration

@Singleton
class AuditConfigValidator {

    /**
     * The retention [parsed] holds, or null where it is missing or not positive.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedAuditConfig
    ): Duration? = validatePositiveDuration(ctx, "$AUDIT_KEY.retention", parsed.retention)
}
