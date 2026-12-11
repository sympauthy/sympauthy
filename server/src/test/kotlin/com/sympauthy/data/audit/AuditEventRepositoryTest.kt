package com.sympauthy.data.audit

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.bean
import com.sympauthy.data.withFixture
import io.micronaut.json.JsonMapper
import io.micronaut.json.tree.JsonNode
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.LocalDateTime
import java.util.*

/**
 * The record of security events: the event written as a JSON column and read back as the document it was, and
 * the claim the retention sweep takes.
 */
class AuditEventRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the event as the document it was written as`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val document = """{"class_uid":3002,"metadata":{"uid":"a"},"privileges":["openid"],"is_mfa":true}"""

            val saved = saveEvent(event = document, traceId = "0af7651916cd43dd8448eb211c80319c")

            val stored = events.findById(saved.id)!!
            val jsonMapper = database.bean<JsonMapper>()
            assertEquals(
                jsonMapper.readValue(document, JsonNode::class.java),
                jsonMapper.readValue(stored.event, JsonNode::class.java)
            )
            assertEquals(BASE_DATE, stored.creationDate)
            assertEquals("0af7651916cd43dd8448eb211c80319c", stored.traceId)
            assertNull(stored.spanId)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Takes only what was recorded before the cutoff`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val expired = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val kept = saveEvent(creationDate = BASE_DATE)

            val claimed = events.claimExpired(BASE_DATE.minusDays(400), limit = 1_000).map { it.id }

            assertTrue(expired.id in claimed, "The expired event was not claimed.")
            assertFalse(kept.id in claimed, "An event recorded since the cutoff was claimed.")
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Takes no more than it asked for`(database: Database) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        saveEvent(creationDate = BASE_DATE.minusDays(500))
        saveEvent(creationDate = BASE_DATE.minusDays(500))

        assertEquals(1, events.claimExpired(BASE_DATE, limit = 1).size)
        assertEquals(2, events.claimExpired(BASE_DATE, limit = 2).size)
    }

    /**
     * The holder is driven over a connection of its own so its transaction stays open while the claim runs.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Skips what another run is holding rather than waiting for it`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val held = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val free = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val holder = database.bean<ConnectionFactory>().create().awaitFirst()

            try {
                holder.hold(held.id)

                val claimed = events.claimExpired(BASE_DATE, limit = 1_000).map { it.id }

                assertFalse(held.id in claimed, "An event another run was holding was claimed anyway.")
                assertTrue(free.id in claimed, "An event nobody held was skipped, so nothing was claimed at all.")
            } finally {
                holder.rollbackTransaction().awaitFirstOrNull()
                holder.close().awaitFirstOrNull()
            }
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByIdIn - Removes the events named and no other`(database: Database) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        val deleted = saveEvent()
        val kept = saveEvent()

        assertEquals(1, events.deleteByIdIn(listOf(deleted.id)))

        assertNull(events.findById(deleted.id))
        assertEquals(kept.id, events.findById(kept.id)?.id)
    }

    /** Opens a transaction on this connection and holds [id] in it, leaving both open. */
    private suspend fun Connection.hold(id: UUID) {
        beginTransaction().awaitFirstOrNull()
        createStatement("SELECT id FROM audit_events WHERE id = '$id' FOR UPDATE")
            .execute()
            .awaitFirst()
            .map { row, _ -> row.get(0) }
            .awaitFirstOrNull()
    }

    private suspend fun RepositoryFixture.saveEvent(
        creationDate: LocalDateTime = BASE_DATE,
        event: String = """{"class_uid":3002}""",
        traceId: String? = null
    ): AuditEventEntity {
        val events = repository<AuditEventRepository>()
        return events.save(
            AuditEventEntity(
                id = UUID.randomUUID(),
                creationDate = creationDate,
                event = event,
                traceId = traceId,
                spanId = null
            )
        ).also { saved -> deleteOnEnd { events.deleteById(saved.id) } }
    }
}
