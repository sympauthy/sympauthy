package com.sympauthy.config.audit

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class AuditConfigFactory(
    @Inject private val auditParser: AuditConfigParser,
    @Inject private val auditValidator: AuditConfigValidator
) {

    @Singleton
    fun providesAuditConfig(
        properties: AuditConfigurationProperties
    ): AuditConfig {
        val ctx = ConfigParsingContext()
        val parsed = auditParser.parse(ctx, properties)
        val retention = auditValidator.validate(ctx, parsed)
        return if (ctx.hasErrors || retention == null) DisabledAuditConfig(ctx.errors)
        else EnabledAuditConfig(
            retention = retention
        )
    }
}
