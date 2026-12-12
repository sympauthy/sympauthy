package com.sympauthy.data.audit

import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.bean
import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.claim.CollectedClaimRepository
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
 * The record of security events: the event written as a JSON column and read back as the document it was, the
 * claim the retention sweep takes, and the page the administration API reads it by.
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
    fun `claimExpiredIds - Takes only what was recorded before the cutoff`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val expired = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val kept = saveEvent(creationDate = BASE_DATE)

            val claimed = events.claimExpiredIds(BASE_DATE.minusDays(400), limit = 1_000)

            assertTrue(expired.id in claimed, "The expired event was not claimed.")
            assertFalse(kept.id in claimed, "An event recorded since the cutoff was claimed.")
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpiredIds - Takes no more than it asked for`(database: Database) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        saveEvent(creationDate = BASE_DATE.minusDays(500))
        saveEvent(creationDate = BASE_DATE.minusDays(500))

        assertEquals(1, events.claimExpiredIds(BASE_DATE, limit = 1).size)
        assertEquals(2, events.claimExpiredIds(BASE_DATE, limit = 2).size)
    }

    /**
     * The holder is driven over a connection of its own so its transaction stays open while the claim runs.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpiredIds - Skips what another run is holding rather than waiting for it`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val held = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val free = saveEvent(creationDate = BASE_DATE.minusDays(500))
            val holder = database.bean<ConnectionFactory>().create().awaitFirst()

            try {
                holder.hold(held.id)

                val claimed = events.claimExpiredIds(BASE_DATE, limit = 1_000)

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

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Keeps the activities asked for, and the outcome`(database: Database) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        val client = uniqueClientId()
        val logon = saveEvent(activity = "LOGON", clientId = client)
        val failedLogon = saveEvent(activity = "LOGON", failure = "INVALID_CREDENTIALS", clientId = client)
        saveEvent(activity = "LOGOFF", clientId = client)

        val logons = events.findPage(
            AuditEventCriteria(activities = setOf("LOGON"), clientIds = listOf(oneOf(client))),
            newestFirst = false, page = 0, size = 10
        )
        val failures = events.findPage(
            AuditEventCriteria(failed = true, clientIds = listOf(oneOf(client))),
            newestFirst = false, page = 0, size = 10
        )
        val none = events.findPage(
            AuditEventCriteria(activities = emptySet(), clientIds = listOf(oneOf(client))),
            newestFirst = false, page = 0, size = 10
        )

        assertEquals(setOf(logon.id, failedLogon.id), logons.content.map(AuditEventEntity::id).toSet())
        assertEquals(listOf(failedLogon.id), failures.content.map(AuditEventEntity::id))
        assertEquals(0, none.totalSize)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Keeps an event about no account where an account is excluded`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val client = uniqueClientId()
            val excluded = UUID.randomUUID()
            val other = saveEvent(aboutUserId = UUID.randomUUID(), clientId = client)
            val aboutNoAccount = saveEvent(aboutClientId = client)
            saveEvent(aboutUserId = excluded, clientId = client)

            val page = events.findPage(
                AuditEventCriteria(
                    aboutUserIds = listOf(AuditEventCondition.NoneOf(excluded)),
                    clientIds = listOf(oneOf(client))
                ),
                newestFirst = false, page = 0, size = 10
            )

            assertEquals(setOf(other.id, aboutNoAccount.id), page.content.map(AuditEventEntity::id).toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Reads a client off every column naming one`(database: Database) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        val client = uniqueClientId()
        val user = UUID.randomUUID()
        val about = saveEvent(aboutUserId = user, aboutClientId = client)
        val actor = saveEvent(aboutUserId = user, actorClientId = client)
        val concerned = saveEvent(aboutUserId = user, clientId = client)
        val unrelated = saveEvent(aboutUserId = user, clientId = uniqueClientId())

        val naming = events.findPage(
            AuditEventCriteria(clientIds = listOf(oneOf(client))),
            newestFirst = false, page = 0, size = 10
        )
        val notNaming = events.findPage(
            AuditEventCriteria(
                aboutUserIds = listOf(AuditEventCondition.OneOf(listOf(user))),
                clientIds = listOf(AuditEventCondition.NoneOf(client))
            ),
            newestFirst = false, page = 0, size = 10
        )

        assertEquals(setOf(about.id, actor.id, concerned.id), naming.content.map(AuditEventEntity::id).toSet())
        assertEquals(listOf(unrelated.id), notNaming.content.map(AuditEventEntity::id))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Bounds the moment written, orders by it either way, and counts what it kept`(
        database: Database
    ) = withFixture(database) {
        val events = repository<AuditEventRepository>()
        val client = uniqueClientId()
        val first = saveEvent(creationDate = BASE_DATE.minusHours(3), clientId = client)
        val second = saveEvent(creationDate = BASE_DATE.minusHours(2), clientId = client)
        val third = saveEvent(creationDate = BASE_DATE.minusHours(1), clientId = client)
        saveEvent(creationDate = BASE_DATE, clientId = client)
        val criteria = AuditEventCriteria(
            creationDates = listOf(
                AuditEventCondition.Compared(AuditEventComparison.GTE, BASE_DATE.minusHours(3)),
                AuditEventCondition.Compared(AuditEventComparison.LT, BASE_DATE)
            ),
            clientIds = listOf(oneOf(client))
        )

        val oldestFirst = events.findPage(criteria, newestFirst = false, page = 0, size = 2)
        val newestFirst = events.findPage(criteria, newestFirst = true, page = 0, size = 2)
        val lastPage = events.findPage(criteria, newestFirst = true, page = 1, size = 2)

        assertEquals(listOf(first.id, second.id), oldestFirst.content.map(AuditEventEntity::id))
        assertEquals(listOf(third.id, second.id), newestFirst.content.map(AuditEventEntity::id))
        assertEquals(listOf(first.id), lastPage.content.map(AuditEventEntity::id))
        assertEquals(3, newestFirst.totalSize)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Searches the clients, the address and the id, ignoring case`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val client = uniqueClientId()
            val address = "203.0.113.${(1..254).random()}-${UUID.randomUUID()}"
            val byClient = saveEvent(actorClientId = client)
            val byAddress = saveEvent(address = address)
            val byId = saveEvent()

            fun search(text: String) = AuditEventCriteria(search = AuditEventSearch(text, emptyList(), text))

            assertEquals(
                listOf(byClient.id),
                events.findPage(search(client.uppercase()), false, 0, 10).content.map(AuditEventEntity::id)
            )
            assertEquals(
                listOf(byAddress.id),
                events.findPage(search(address.drop(4)), false, 0, 10).content.map(AuditEventEntity::id)
            )
            assertEquals(
                listOf(byId.id),
                events.findPage(search(byId.id.toString().uppercase()), false, 0, 10).content
                    .map(AuditEventEntity::id)
            )
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Reads a wildcard and a quote in the search as themselves`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val client = uniqueClientId()
            val quoted = saveEvent(address = "it's_%-$client")
            saveEvent(address = "its--$client")

            val page = events.findPage(
                AuditEventCriteria(search = AuditEventSearch("'s_%-$client", emptyList(), "'s_%-$client")),
                newestFirst = false, page = 0, size = 10
            )

            assertEquals(listOf(quoted.id), page.content.map(AuditEventEntity::id))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Matches an event about an account holding one of the claims searched`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val client = uniqueClientId()
            val address = "ana-${UUID.randomUUID()}@example.com"
            val ana = newUser()
            saveClaim(ana, "email", address)
            val aboutAna = saveEvent(aboutUserId = ana, clientId = client)
            val other = newUser()
            saveClaim(other, "name", address)
            saveEvent(aboutUserId = other, clientId = client)

            val page = events.findPage(
                AuditEventCriteria(
                    clientIds = listOf(oneOf(client)),
                    search = AuditEventSearch(address.uppercase(), listOf("email"), address.uppercase())
                ),
                newestFirst = false, page = 0, size = 10
            )

            assertEquals(listOf(aboutAna.id), page.content.map(AuditEventEntity::id))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findPage - Matches no account a session is still signing up`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val client = uniqueClientId()
            val address = "provisional-${UUID.randomUUID()}@example.com"
            val session = newSession()
            val provisional = newUser(sessionId = session.id)
            saveClaim(provisional, "email", address, sessionId = session.id)
            saveEvent(aboutUserId = provisional, clientId = client)

            val page = events.findPage(
                AuditEventCriteria(
                    clientIds = listOf(oneOf(client)),
                    search = AuditEventSearch(address, listOf("email"), address)
                ),
                newestFirst = false, page = 0, size = 10
            )

            assertEquals(0, page.totalSize)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findDistinctClientIds - Names each client once, from every column naming one`(database: Database) =
        withFixture(database) {
            val events = repository<AuditEventRepository>()
            val about = uniqueClientId()
            val actor = uniqueClientId()
            val concerned = uniqueClientId()
            saveEvent(aboutClientId = about)
            saveEvent(actorClientId = actor, clientId = concerned)
            saveEvent(clientId = concerned)

            val clientIds = events.findDistinctClientIds()

            listOf(about, actor, concerned).forEach { clientId ->
                assertEquals(1, clientIds.count { it == clientId }, "$clientId is not named exactly once.")
            }
        }

    /** Saves the claim [claim] of [userId] holding [value], as the claims' mapper stores one. */
    private suspend fun RepositoryFixture.saveClaim(
        userId: UUID,
        claim: String,
        value: String,
        sessionId: UUID? = null
    ) {
        val claims = repository<CollectedClaimRepository>()
        claims.save(
            CollectedClaimEntity(
                userId = userId,
                claim = claim,
                value = repository<ClaimValueMapper>().toEntity(value),
                foldedEqualityHash = null,
                verified = null,
                collectionDate = BASE_DATE,
                verificationDate = null,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { claims.deleteById(id) } }
    }

    private fun uniqueClientId() = "AuditEventRepositoryTest-${UUID.randomUUID()}"

    private fun oneOf(clientId: String) = AuditEventCondition.OneOf(listOf(clientId))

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
        traceId: String? = null,
        activity: String = "LOGON",
        failure: String? = null,
        aboutUserId: UUID? = null,
        aboutClientId: String? = null,
        actorClientId: String? = null,
        clientId: String? = null,
        address: String? = null
    ): AuditEventEntity {
        val events = repository<AuditEventRepository>()
        return events.save(
            AuditEventEntity(
                id = UUID.randomUUID(),
                creationDate = creationDate,
                event = event,
                traceId = traceId,
                spanId = null,
                activity = activity,
                failure = failure,
                aboutUserId = aboutUserId,
                aboutClientId = aboutClientId,
                actorClientId = actorClientId,
                clientId = clientId,
                address = address
            )
        ).also { saved -> deleteOnEnd { events.deleteById(saved.id) } }
    }
}
