package com.sympauthy.platform.monitoring.telemetry

import com.sympauthy.platform.monitoring.manager.ConditionDeclarer
import com.sympauthy.platform.monitoring.model.Condition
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
