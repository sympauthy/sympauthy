package com.sympauthy.platform.telemetry

import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionDeclarer
import io.micronaut.context.annotation.Requires
import jakarta.inject.Singleton

/**
 * Declares the collector wherever telemetry is exported.
 */
@Singleton
@Requires(property = TELEMETRY_ENABLED, notEquals = "false")
class CollectorConditionDeclarer : ConditionDeclarer {
    override suspend fun listDeclared(): List<Condition> = listOf(Condition.Collector)
}
