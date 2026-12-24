package com.sympauthy.it.condition

import com.sympauthy.it.AuditLogRecord.Companion.CREATE_USER
import com.sympauthy.it.AuditLogRecord.Companion.LOGON
import com.sympauthy.it.AuditLogRecord.Companion.UPDATE_USER
import com.sympauthy.it.Database
import com.sympauthy.it.MockCollector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Condition scenario — **a collector that cannot take the record of security events loses none of it: every event
 * written while it is down arrives once it is back, and `/health` lists the collector as degraded until then.**
 *
 * The scenario exports to a mock collector answering every export `503`, and signs a person up and in: `/health`
 * reports the collector degraded, and nothing has been taken. Once the collector answers, the Create, Update and two
 * Logons written meanwhile arrive, and the collector is reported up once its quiet period has passed.
 *
 * Source: [#310](https://github.com/sympauthy/sympauthy/issues/310), and `docs/design/audit.md`.
 */
@Tag("condition")
class CollectorConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "every event written while the collector is down arrives once it is back on {0}")
    @EnumSource(Database::class)
    fun everyEventWrittenWhileTheCollectorIsDownArrivesOnceItIsBack(database: Database) {
        MockCollector().use { collector ->
            collector.isDown = true
            withCustomContainer(
                database,
                build = { fixture, (registry) ->
                    container(fixture, config(registry) and ADMIN_TURNED_OFF and collector.config(), registry)
                },
            ) { sympauthy, (registry) ->
                signUp(registry)
                signIn(sympauthy, registry, DEFAULT_EMAIL)

                val degraded = awaitHealth(sympauthy) { it.indicator("collector").status == "DEGRADED" }
                assertIndicator(degraded, "collector", "DEGRADED", "none")
                assertEquals(emptyList<Any>(), collector.records, "a collector that is down takes nothing")

                collector.isDown = false
                collector.awaitRecords(listOf(CREATE_USER, UPDATE_USER, LOGON, LOGON))
                awaitHealth(sympauthy) { it.indicator("collector").status == "UP" }
            }
        }
    }
}
