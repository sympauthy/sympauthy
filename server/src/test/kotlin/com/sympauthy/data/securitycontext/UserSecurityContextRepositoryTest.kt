package com.sympauthy.data.securitycontext

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import com.sympauthy.platform.isRowAlreadyThere
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.LocalDateTime
import java.util.*

/**
 * The places a person signs in from: the key two sightings collapse on, the derived update naming the columns a
 * sighting moves, the claim the sweep takes, written as raw SQL, and the delete that re-asserts what the claim
 * selected by.
 */
class UserSecurityContextRepositoryTest {

    private val fingerprint = "a".repeat(64)
    private val otherFingerprint = "b".repeat(64)

    /**
     * A departure from leaving a constraint to the database: `UserSecurityContextManager` recognises this
     * violation and folds again as an update, so a dialect not enforcing the index leaves that branch
     * unreachable and duplicates a person's places instead. The H2 spelling of `consents` drops its
     * partial unique index, which is what makes proving this one on every dialect worth a case.
     *
     * The refusal is asserted through the predicate that manager reads it with: what the branch needs is
     * not a type the framework happens to raise but a refusal it still recognises as this key being taken.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Refuses a second row for one place and one person, on either dialect`(database: Database) =
        withFixture(database) {
            val userId = newUser()
            saveContext(userId, fingerprint)

            val refusal = assertThrows<Exception> { saveContext(userId, fingerprint) }

            assertTrue(refusal.isRowAlreadyThere(), "The refusal does not read as the key being taken.")
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateLastSeenDate - Moves the sighting, the count and the location`(database: Database) =
        withFixture(database) {
            val contexts = repository<UserSecurityContextRepository>()
            val userId = newUser()
            val saved = saveContext(userId, fingerprint, city = "Lyon")
            val seenAgain = BASE_DATE.plusDays(3)

            contexts.updateLastSeenDate(
                id = saved.id!!,
                lastSeenDate = seenAgain,
                observationCount = 2,
                countryCode = "FR",
                regionCode = null,
                region = null,
                city = "Paris",
                timeZone = "Europe/Paris"
            )

            val stored = contexts.findById(saved.id!!)!!
            assertEquals(seenAgain, stored.lastSeenDate)
            assertEquals(2, stored.observationCount)
            assertEquals("Paris", stored.city)
            assertEquals("FR", stored.countryCode)
            // The first sighting is what the row was opened with and is never moved.
            assertEquals(BASE_DATE, stored.firstSeenDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Takes only what was last seen before the cutoff`(database: Database) =
        withFixture(database) {
            val contexts = repository<UserSecurityContextRepository>()
            val userId = newUser()
            val stale = saveContext(userId, fingerprint, lastSeenDate = BASE_DATE.minusDays(200))
            val fresh = saveContext(userId, otherFingerprint, lastSeenDate = BASE_DATE)

            val claimed = contexts.claimExpired(BASE_DATE.minusDays(100), limit = 1_000).map { it.id }

            assertTrue(stale.id in claimed, "The stale place was not claimed.")
            assertFalse(fresh.id in claimed, "A place seen since the cutoff was claimed.")
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Takes no more than it asked for`(database: Database) = withFixture(database) {
        val contexts = repository<UserSecurityContextRepository>()
        val userId = newUser()
        saveContext(userId, fingerprint, lastSeenDate = BASE_DATE.minusDays(200))
        saveContext(userId, otherFingerprint, lastSeenDate = BASE_DATE.minusDays(200))

        assertEquals(1, contexts.claimExpired(BASE_DATE, limit = 1).size)
        assertEquals(2, contexts.claimExpired(BASE_DATE, limit = 2).size)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `claimExpired - Skips what another run is holding rather than waiting for it`(database: Database) =
        withFixture(database) {
            val contexts = repository<UserSecurityContextRepository>()
            val userId = newUser()
            val held = saveContext(userId, fingerprint, lastSeenDate = BASE_DATE.minusDays(200))
            val free = saveContext(userId, otherFingerprint, lastSeenDate = BASE_DATE.minusDays(200))
            holding("SELECT id FROM user_security_contexts WHERE id = '${held.id!!}' FOR UPDATE") {
                val claimed = contexts.claimExpired(BASE_DATE, limit = 1_000).map { it.id }

                assertFalse(held.id in claimed, "A place another run was holding was claimed anyway.")
                assertTrue(free.id in claimed, "A place nobody held was skipped, so nothing was claimed at all.")
            }
        }

    /**
     * The fold writes this table too, so a place somebody signed in from again between the claim and the
     * delete has to survive it. The predicate is re-asserted for exactly this.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByIdInAndLastSeenDateLessThan - Leaves a row seen again since it was claimed`(
        database: Database
    ) = withFixture(database) {
        val contexts = repository<UserSecurityContextRepository>()
        val userId = newUser()
        val seenAgain = saveContext(userId, fingerprint, lastSeenDate = BASE_DATE.plusDays(1))

        val deleted = contexts.deleteByIdInAndLastSeenDateLessThan(listOf(seenAgain.id!!), BASE_DATE)

        assertEquals(0, deleted)
        assertNotNull(contexts.findById(seenAgain.id!!))
    }

    private suspend fun RepositoryFixture.saveContext(
        userId: UUID,
        fingerprint: String,
        userAgent: String? = null,
        city: String? = null,
        lastSeenDate: LocalDateTime = BASE_DATE
    ): UserSecurityContextEntity {
        val contexts = repository<UserSecurityContextRepository>()
        return contexts.save(
            UserSecurityContextEntity(
                userId = userId,
                fingerprint = fingerprint,
                ip = "203.0.113.7",
                userAgent = userAgent,
                city = city,
                firstSeenDate = BASE_DATE,
                lastSeenDate = lastSeenDate
            )
        ).also { saved -> deleteOnEnd { contexts.deleteById(saved.id!!) } }
    }
}
