package com.sympauthy.config.admin

import com.sympauthy.config.admin.AdminConfigurationProperties.Companion.ADMIN_KEY
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.core.annotation.Nullable

@ConfigurationProperties(ADMIN_KEY)
interface AdminConfigurationProperties {
    @get:Nullable
    val enabled: String?
    @get:Nullable
    val integratedUi: String?
    @get:Nullable
    val audience: String?

    companion object {
        const val ADMIN_KEY = "admin"
    }
}
