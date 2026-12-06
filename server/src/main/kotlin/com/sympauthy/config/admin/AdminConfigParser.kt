package com.sympauthy.config.admin

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.admin.AdminConfigurationProperties.Companion.ADMIN_KEY
import jakarta.inject.Singleton

data class ParsedAdminConfig(
    val enabled: Boolean?,
    val integratedUi: Boolean?,
    val audience: String?
)

@Singleton
class AdminConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: AdminConfigurationProperties
    ): ParsedAdminConfig {
        val enabled = ctx.parse {
            parser.getBooleanOrThrow(properties, "$ADMIN_KEY.enabled", AdminConfigurationProperties::enabled)
        }
        val integratedUi = ctx.parse {
            parser.getBooleanOrThrow(properties, "$ADMIN_KEY.integrated-ui", AdminConfigurationProperties::integratedUi)
        }
        val audience = ctx.parse {
            parser.getStringOrThrow(properties, "$ADMIN_KEY.audience", AdminConfigurationProperties::audience)
        }
        return ParsedAdminConfig(enabled = enabled, integratedUi = integratedUi, audience = audience)
    }
}
