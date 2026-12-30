package com.sympauthy.data.claim

import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The claims collected against a user: the queries [CollectedClaimRepository] writes as raw SQL, and the
 * criteria query its file declares as an extension, none of which a unit test can reach.
 *
 * What they have to prove compiles either way — that a row is found by the key its own write computed
 * whatever spelling it publishes, that a scalar projection over `MAX` comes back typed, and that setting
 * a claim verified twice keeps the first date.
 */
class CollectedClaimRepositoryTest {

    /** Every claim value this class writes and queries by carries the test class's own name. */
    private val qualifier = "collected-claim-repository-test"
    private val aliceEmail = "alice@$qualifier.test"
    private val bobEmail = "bob@$qualifier.test"
    private val aliceName = "Alice-$qualifier"
    private val bobName = "Bob-$qualifier"
    private val charlieName = "Charlie-$qualifier"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trip a claim, and an absent value as null`(database: Database) = withFixture(database) {
        val claims = repository<CollectedClaimRepository>()
        val userId = newUser()
        val collected = newClaim(userId, "email", aliceEmail, verified = true)
        val absent = newClaim(userId, "phone_number", value = null)

        val storedCollected = claims.findById(collected)
        val storedAbsent = claims.findById(absent)

        assertNotNull(storedCollected)
        assertEquals(encoded(aliceEmail), storedCollected!!.value)
        assertEquals(true, storedCollected.verified)
        assertEquals(BASE_DATE, storedCollected.collectionDate)
        assertEquals(BASE_DATE, storedCollected.verificationDate)
        assertNotNull(storedAbsent)
        assertNull(storedAbsent!!.value)
        assertNull(storedAbsent.verified)
        assertNull(storedAbsent.verificationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMaxCollectionDateByUserId - Return the latest collection date`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val userId = newUser()
            newClaim(userId, "email", aliceEmail, collectionDate = BASE_DATE)
            newClaim(userId, "name", aliceName, collectionDate = BASE_DATE.plusDays(2))

            val latest = claims.findMaxCollectionDateByUserId(userId)

            assertEquals(BASE_DATE.plusDays(2), latest)
        }

    /**
     * The aggregate answers for a user with no claim at all, where `MAX` over no row is a null the
     * projection has to carry back rather than an empty result the mapper would reject.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMaxCollectionDateByUserId - Return null when the user has no claim`(database: Database) =
        withFixture(database) {
            val userId = newUser()

            val latest = repository<CollectedClaimRepository>().findMaxCollectionDateByUserId(userId)

            assertNull(latest)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMaxCollectionDateByUserIdAndClaimInList - Return the latest collection date of the listed claims`(
        database: Database
    ) = withFixture(database) {
        val claims = repository<CollectedClaimRepository>()
        val userId = newUser()
        newClaim(userId, "email", aliceEmail, collectionDate = BASE_DATE)
        newClaim(userId, "name", aliceName, collectionDate = BASE_DATE.plusDays(1))
        newClaim(userId, "nickname", bobName, collectionDate = BASE_DATE.plusDays(2))

        val latest = claims.findMaxCollectionDateByUserIdAndClaimInList(userId, listOf("email", "name"))

        assertEquals(BASE_DATE.plusDays(1), latest)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMaxCollectionDateByUserIdAndClaimInList - Return null when no claim is listed`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val userId = newUser()
            newClaim(userId, "email", aliceEmail, collectionDate = BASE_DATE)

            val latest = claims.findMaxCollectionDateByUserIdAndClaimInList(userId, emptyList())

            assertNull(latest)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateClaimsToVerified - Verify the claim and date it`(database: Database) = withFixture(database) {
        val claims = repository<CollectedClaimRepository>()
        val userId = newUser()
        val id = newClaim(userId, "email", aliceEmail)
        val verifiedAt = BASE_DATE.plusDays(1)

        val verified = claims.updateClaimsToVerified(userId, "email", encoded(aliceEmail)!!, verifiedAt)

        assertEquals(1, verified)
        val stored = claims.findById(id)
        assertEquals(true, stored?.verified)
        assertEquals(verifiedAt, stored?.verificationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateClaimsToVerified - Leave a claim holding another value alone`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val userId = newUser()
            val id = newClaim(userId, "email", aliceEmail)

            val verified = claims.updateClaimsToVerified(userId, "email", encoded(bobEmail)!!, BASE_DATE.plusDays(1))

            assertEquals(0, verified)
            val stored = claims.findById(id)!!
            assertNull(stored.verified)
            assertNull(stored.verificationDate)
        }

    /**
     * The `CASE WHEN verified IS TRUE` is the whole point of the statement: a second verification must
     * leave the date the first one wrote.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateClaimsToVerified - Keep the date of an already verified claim`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val userId = newUser()
            val id = newClaim(userId, "email", aliceEmail)
            val firstVerification = BASE_DATE.plusDays(1)

            claims.updateClaimsToVerified(userId, "email", encoded(aliceEmail)!!, firstVerification)
            claims.updateClaimsToVerified(userId, "email", encoded(aliceEmail)!!, BASE_DATE.plusDays(5))

            val stored = claims.findById(id)
            assertEquals(true, stored?.verified)
            assertEquals(firstVerification, stored?.verificationDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateClaimsToVerified - Leave another claim of the user alone`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val userId = newUser()
            newClaim(userId, "email", aliceEmail)
            val untouched = newClaim(userId, "name", aliceName)

            claims.updateClaimsToVerified(userId, "email", encoded(aliceEmail)!!, BASE_DATE.plusDays(1))

            val stored = claims.findById(untouched)!!
            assertNull(stored.verified)
            assertNull(stored.verificationDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Find the claim of a pair holding that pair's key`(database: Database) =
        withFixture(database) {
            val users = seedUsers()
            val claims = repository<CollectedClaimRepository>()

            val found = claims.findCommittedClaimsMatching(
                listOf("email" to keyOf(bobEmail), "phone_number" to keyOf(bobEmail))
            )

            assertEquals(listOf(users.bobId), found.map { it.userId })
            assertTrue(claims.findCommittedClaimsMatching(listOf("name" to keyOf(bobEmail))).isEmpty())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Find a row written in one spelling by the key of another`(
        database: Database
    ) = withFixture(database) {
        // The whole point of the column: the row publishes the capitalisation its owner chose, and the
        // key it is found by folds it away.
        val userId = newUser()
        val typed = "Ada.Lovelace-$qualifier"
        newClaim(userId, "name", typed)
        val claims = repository<CollectedClaimRepository>()

        val found = claims.findCommittedClaimsMatching(listOf("name" to keyOf(typed.uppercase())))

        assertEquals(listOf(userId), found.map { it.userId })
        assertEquals(encoded(typed), found.single().value)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Match a key only under the claim it was offered for`(
        database: Database
    ) = withFixture(database) {
        val users = seedUsers()
        val claims = repository<CollectedClaimRepository>()

        assertTrue(claims.findCommittedClaimsMatching(listOf("email" to keyOf(bobName))).isEmpty())
        assertEquals(
            listOf(users.bobId),
            claims.findCommittedClaimsMatching(listOf("name" to keyOf(bobName))).map { it.userId }
        )
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Return every row any of the pairs names`(database: Database) =
        withFixture(database) {
            val users = seedUsers()
            val claims = repository<CollectedClaimRepository>()

            val found = claims.findCommittedClaimsMatching(
                listOf("email" to keyOf(aliceEmail), "name" to keyOf(bobName))
            )

            assertEquals(setOf(users.aliceId, users.bobId, users.charlieId), found.map { it.userId }.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Return nothing when no pair is offered`(database: Database) =
        withFixture(database) {
            seedUsers()

            assertTrue(repository<CollectedClaimRepository>().findCommittedClaimsMatching(emptyList()).isEmpty())
        }

    /**
     * Three users, of which the first and the third share an email and differ by name, so that a query
     * over both claims separates them and a query over the email alone does not.
     */
    private suspend fun RepositoryFixture.seedUsers(): SeededUsers {
        val aliceId = newUser()
        val bobId = newUser()
        val charlieId = newUser()
        newClaim(aliceId, "email", aliceEmail)
        newClaim(aliceId, "name", aliceName)
        newClaim(bobId, "email", bobEmail)
        newClaim(bobId, "name", bobName)
        newClaim(charlieId, "email", aliceEmail)
        newClaim(charlieId, "name", charlieName)
        return SeededUsers(aliceId, bobId, charlieId)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findCommittedClaimsMatching - Hide a claim a session is still signing up`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val session = newSession()
            val userId = newUser(sessionId = session.id)
            val email = "provisional@$qualifier.test"
            newClaim(userId, "email", email, sessionId = session.id)
            val pair = listOf("email" to keyOf(email))

            assertTrue(claims.findCommittedClaimsMatching(pair).isEmpty())

            assertEquals(1, claims.clearSessionId(userId, session.id!!))

            assertEquals(listOf(userId), claims.findCommittedClaimsMatching(pair).map { it.userId })
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promote the claims of that session and no other`(database: Database) =
        withFixture(database) {
            val claims = repository<CollectedClaimRepository>()
            val session = newSession()
            val otherSession = newSession()
            val userId = newUser(sessionId = session.id)
            val otherUserId = newUser(sessionId = otherSession.id)
            val promoted = newClaim(userId, "email", "one@$qualifier.test", sessionId = session.id)
            val untouched = newClaim(otherUserId, "email", "two@$qualifier.test", sessionId = otherSession.id)

            assertEquals(1, claims.clearSessionId(userId, session.id!!))

            assertNull(claims.findById(promoted)?.sessionId)
            assertEquals(otherSession.id, claims.findById(untouched)?.sessionId)
        }

    private class SeededUsers(val aliceId: UUID, val bobId: UUID, val charlieId: UUID)

    /** A claim is stored as the JSON its mapper writes, so a read of the row has to expect the same. */
    private fun RepositoryFixture.encoded(value: Any?): String? =
        repository<ClaimValueMapper>().toEntity(value)

    /** The key an identifier row is found by, as the mapper that wrote the row computed it. */
    private fun RepositoryFixture.keyOf(value: String): Long =
        repository<ClaimValueMapper>().toFoldedEqualityHash(value)!!
}
