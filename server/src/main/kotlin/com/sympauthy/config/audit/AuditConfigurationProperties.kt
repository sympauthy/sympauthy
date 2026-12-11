package com.sympauthy.config.audit

import com.sympauthy.config.audit.AuditConfigurationProperties.Companion.AUDIT_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(AUDIT_KEY)
interface AuditConfigurationProperties {
    @get:Nullable
    val retention: String?

    companion object {
        const val AUDIT_KEY = "audit"
    }
}
