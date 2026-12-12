package com.sympauthy.data.grant

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import com.sympauthy.platform.isRowAlreadyThere
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The arrays a grant carries, the two reads telling a live grant from one that is not, the reads a revocation
 * and the administrator's collection select by — a revocation's selecting the live grants, each by a different
 * key — the update revoking a grant by its identifier, which leaves one already revoked or lapsed as it was, and
 * the delete collecting the finished ones.
 */
class GrantRepositoryTest {

    private val clientId = "grant-repository-test-client"
    private val otherClientId = "grant-repository-test-other-client"
    private val audienceId = "grant-repository-test-audience"
    private val otherAudienceId = "grant-repository-test-other-audience"
    private val earlierRevokedAt = BASE_DATE.plusMinutes(30)
    private val revokedAt = BASE_DATE.plusHours(1)
    private val liveUntil = revokedAt.plusHours(1)

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the three scope arrays`(database: Database) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val id = newGrant(
            newUser(),
            grantedScopes = arrayOf("admin"),
            consentedScopes = arrayOf("openid", "profile"),
            clientScopes = emptyArray()
        )

        val stored = grants.findById(id)

        assertNotNull(stored)
        assertArrayEquals(arrayOf("admin"), stored!!.grantedScopes)
        assertArrayEquals(arrayOf("openid", "profile"), stored.consentedScopes)
        assertArrayEquals(emptyArray<String>(), stored.clientScopes)
        assertEquals("authorization_code", stored.grantType)
        assertEquals(BASE_DATE, stored.creationDate)
    }

    /** A client-credentials grant carries neither a user nor a session, and both columns admit null. */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips a grant bound to no user and no session`(database: Database) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val id = newGrant(userId = null, sessionId = null, grantType = "client_credentials")

        val stored = grants.findById(id)

        assertNotNull(stored)
        assertNull(stored!!.userId)
        assertNull(stored.sessionId)
        assertNull(stored.actorGrantId)
        assertNull(stored.expirationDate)
        assertNull(stored.revokedAt)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the authentication date, the asked-for claims and the lifetime`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val authenticationDate = BASE_DATE.minusMinutes(2)
            val id = newGrant(
                newUser(),
                authenticationDate = authenticationDate,
                requestedIdTokenClaims = arrayOf("loyalty_tier"),
                requestedUserinfoClaims = arrayOf("shoe_size", "loyalty_tier"),
                expirationDate = liveUntil
            )
            val withoutAny = newGrant(userId = null, sessionId = null, grantType = "client_credentials")

            val stored = grants.findById(id)!!
            val storedWithoutAny = grants.findById(withoutAny)!!

            assertEquals(authenticationDate, stored.authenticationDate)
            assertArrayEquals(arrayOf("loyalty_tier"), stored.requestedIdTokenClaims)
            assertArrayEquals(arrayOf("shoe_size", "loyalty_tier"), stored.requestedUserinfoClaims)
            assertEquals(liveUntil, stored.expirationDate)
            assertNull(storedWithoutAny.authenticationDate)
            assertArrayEquals(emptyArray<String>(), storedWithoutAny.requestedIdTokenClaims)
            assertArrayEquals(emptyArray<String>(), storedWithoutAny.requestedUserinfoClaims)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Refuses a second grant for one session, as the key being taken`(database: Database) =
        withFixture(database) {
            val sessionId = UUID.randomUUID()
            newGrant(newUser(), sessionId = sessionId)

            val refusal = assertThrows<Exception> { newGrant(newUser(), sessionId = sessionId) }

            assertTrue(refusal.isRowAlreadyThere(), "The refusal does not read as the key being taken.")
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Admits any number of grants no session opened`(database: Database) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val first = newGrant(userId = null, sessionId = null, grantType = "client_credentials")
        val second = newGrant(userId = null, sessionId = null, grantType = "client_credentials")

        assertNotNull(grants.findById(first))
        assertNotNull(grants.findById(second))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsAt - Reads the grants a revocation at that moment would reach, and no other`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val live = saveLiveGrant(userId)
            val pending = newGrant(userId, clientId = clientId, audienceId = audienceId)
                .also { newCode(it, "grant-repository-test-find-live-code", expirationDate = liveUntil) }
            val revokedEarlier = saveRevokedEarlierGrant(userId)
            val lapsed = saveLapsedGrant(userId)
            val pastItsLifetime = newGrant(
                userId,
                clientId = clientId,
                audienceId = audienceId,
                expirationDate = revokedAt.minusMinutes(1)
            ).also { newToken(it, expirationDate = null, type = "REFRESH") }

            val found = grants.findLiveIdsAt(revokedAt).toSet()

            assertEquals(
                setOf(live, pending),
                found.intersect(setOf(live, pending, revokedEarlier, lapsed, pastItsLifetime))
            )
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveByIdAt - Reads the grant only where a revocation at that moment would reach it`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val live = saveLiveGrant(userId)
            val lapsed = saveLapsedGrant(userId)

            assertEquals(live, grants.findLiveByIdAt(live, revokedAt)?.id)
            assertNull(grants.findLiveByIdAt(lapsed, revokedAt))
            assertNull(grants.findLiveByIdAt(UUID.randomUUID(), revokedAt))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByIdInAt - Selects the live grants among those it names`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val first = saveLiveGrant(userId)
            val second = saveLiveGrant(userId, clientId = otherClientId)
            val revokedEarlier = saveRevokedEarlierGrant(userId)
            val lapsed = saveLapsedGrant(userId)
            val tokenless = newGrant(userId, clientId = clientId, audienceId = audienceId)
            saveLiveGrant(userId)

            val found = grants.findLiveIdsByIdInAt(listOf(first, second, revokedEarlier, lapsed, tokenless), revokedAt)

            assertEquals(setOf(first, second), found.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByIdInAt - Takes a grant holding a token without an expiry as live`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val id = newGrant(newUser(), clientId = clientId, audienceId = audienceId)
            newToken(id, expirationDate = null, type = "REFRESH")

            assertEquals(listOf(id), grants.findLiveIdsByIdInAt(listOf(id), revokedAt))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByIdInAt - Takes a grant whose code is still to be exchanged as live`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val id = newGrant(newUser(), clientId = clientId, audienceId = audienceId)
            newCode(id, "grant-repository-test-pending-code", expirationDate = liveUntil)

            assertEquals(listOf(id), grants.findLiveIdsByIdInAt(listOf(id), revokedAt))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByIdInAt - Leaves out a grant whose code is exchanged or expired, with no token`(
        database: Database
    ) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val exchanged = newGrant(newUser(), clientId = clientId, audienceId = audienceId)
        newCode(
            exchanged, "grant-repository-test-exchanged-code",
            expirationDate = liveUntil, exchangeDate = BASE_DATE
        )
        val expired = newGrant(newUser(), clientId = clientId, audienceId = audienceId)
        newCode(expired, "grant-repository-test-expired-code", expirationDate = revokedAt.minusMinutes(1))

        assertTrue(grants.findLiveIdsByIdInAt(listOf(exchanged, expired), revokedAt).isEmpty())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByIdInAt - Leaves out a grant past its own lifetime`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val id = newGrant(
                newUser(),
                clientId = clientId,
                audienceId = audienceId,
                expirationDate = revokedAt.minusMinutes(1)
            )
            newToken(id, expirationDate = null, type = "REFRESH")

            assertTrue(grants.findLiveIdsByIdInAt(listOf(id), revokedAt).isEmpty())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByActorGrantIdInAt - Selects the live grants exchanged from any of them`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val firstActor = saveLiveGrant(userId = null, grantType = "client_credentials", sessionId = null)
            val secondActor = saveLiveGrant(userId = null, grantType = "client_credentials", sessionId = null)
            val fromFirst = saveLiveGrant(userId, actorGrantId = firstActor)
            val fromSecond = saveLiveGrant(userId, actorGrantId = secondActor)
            saveRevokedEarlierGrant(userId, actorGrantId = firstActor)
            saveLapsedGrant(userId, actorGrantId = firstActor)
            saveLiveGrant(userId)

            val found = grants.findLiveIdsByActorGrantIdInAt(listOf(firstActor, secondActor), revokedAt)

            assertEquals(setOf(fromFirst, fromSecond), found.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateRevokedAtByIdIn - Revokes the live grants among those it names and counts them`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val first = saveLiveGrant(userId)
            val second = saveLiveGrant(userId, clientId = otherClientId)
            val revokedEarlier = saveRevokedEarlierGrant(userId)
            val lapsed = saveLapsedGrant(userId)
            val unnamed = saveLiveGrant(userId)

            val count = grants.updateRevokedAtByIdIn(
                listOf(first, second, revokedEarlier, lapsed), revokedAt, "ADMIN", userId
            )

            assertEquals(2, count)
            val stored = grants.findById(first)!!
            assertEquals(revokedAt, stored.revokedAt)
            assertEquals("ADMIN", stored.revokedBy)
            assertEquals(userId, stored.revokedById)
            assertEquals(revokedAt, grants.findById(second)?.revokedAt)
            assertNull(grants.findById(unnamed)!!.revokedAt)
            grants.assertLeftAsTheyWere(revokedEarlier, lapsed)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMatching - Finds the grants every set given holds, live or not`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val otherUserId = newUser()
            val live = saveLiveGrant(userId)
            val lapsed = saveLapsedGrant(userId)
            saveLiveGrant(userId, clientId = otherClientId)
            saveLiveGrant(otherUserId)
            saveLiveGrant(userId = null, grantType = "client_credentials", sessionId = null)

            val found = grants.findMatching(
                ids = null,
                userIds = listOf(userId),
                clientIds = listOf(clientId),
                audienceIds = null
            )

            assertEquals(setOf(live, lapsed), found.mapNotNull { it.id }.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findMatching - Finds no grant through an empty set`(database: Database) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val userId = newUser()
        saveLiveGrant(userId)

        assertTrue(grants.findMatching(null, listOf(userId), emptyList(), null).isEmpty())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findDistinctClientIds - Reads each client the stored grants were opened for once`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            saveLiveGrant(userId)
            saveLiveGrant(userId)
            saveLiveGrant(userId, clientId = otherClientId, audienceId = otherAudienceId)

            val clientIds = grants.findDistinctClientIds()
            val audienceIds = grants.findDistinctAudienceIds()

            assertEquals(1, clientIds.count { it == clientId })
            assertTrue(otherClientId in clientIds)
            assertEquals(1, audienceIds.count { it == audienceId })
            assertTrue(otherAudienceId in audienceIds)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByUserIdAndAudienceIdAndActorGrantIdIsNullAt - Selects the live grants of the audience`(
        database: Database
    ) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val userId = newUser()
        val otherUserId = newUser()
        val live = saveLiveGrant(userId)
        val otherClient = saveLiveGrant(userId, clientId = otherClientId)
        saveRevokedEarlierGrant(userId)
        saveLapsedGrant(userId)
        saveLiveGrant(userId, audienceId = otherAudienceId)
        saveLiveGrant(otherUserId)

        val found = grants.findLiveIdsByUserIdAndAudienceIdAndActorGrantIdIsNullAt(userId, audienceId, revokedAt)

        assertEquals(setOf(live, otherClient), found.toSet())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByUserIdAndAudienceIdAndActorGrantIdIsNullAt - Leaves out an act-as grant`(
        database: Database
    ) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val userId = newUser()
        saveLiveGrant(userId, sessionId = null, actorGrantId = UUID.randomUUID())

        val found = grants.findLiveIdsByUserIdAndAudienceIdAndActorGrantIdIsNullAt(userId, audienceId, revokedAt)

        assertTrue(found.isEmpty())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteFinished - Deletes the grants no token is left under, unless a code names them`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val tokenless = newGrant(userId, clientId = clientId, audienceId = audienceId)
            val revokedTokenless = newGrant(userId, revokedAt = earlierRevokedAt, revokedBy = "CLIENT")
            val withToken = saveLiveGrant(userId)
            val namedByCode = newGrant(
                userId,
                revokedAt = earlierRevokedAt,
                revokedBy = "AUTHORIZATION_CODE_REPLAYED"
            )
            newCode(namedByCode, "grant-repository-test-code")

            val count = grants.deleteFinished()

            assertEquals(2, count)
            assertNull(grants.findById(tokenless))
            assertNull(grants.findById(revokedTokenless))
            assertNotNull(grants.findById(withToken))
            assertNotNull(grants.findById(namedByCode))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByPasswordIdInAt - Selects the live grants the passwords opened`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val replaced = UUID.randomUUID()
            val otherReplaced = UUID.randomUUID()
            val live = saveLiveGrant(userId, passwordId = replaced)
            val otherLive = saveLiveGrant(userId, passwordId = otherReplaced)
            saveLiveGrant(userId, passwordId = UUID.randomUUID())
            saveLiveGrant(userId)
            newGrant(userId, passwordId = replaced, revokedAt = earlierRevokedAt, revokedBy = "CLIENT")
                .also { newToken(it, expirationDate = liveUntil) }
            newGrant(userId, passwordId = replaced)
                .also { newToken(it, expirationDate = revokedAt.minusMinutes(1)) }

            val found = grants.findLiveIdsByPasswordIdInAt(listOf(replaced, otherReplaced), revokedAt)

            assertEquals(setOf(live, otherLive), found.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLiveIdsByPasskeyIdAt - Selects the live grants the passkey opened`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val removed = UUID.randomUUID()
            val live = saveLiveGrant(userId, passkeyId = removed)
            saveLiveGrant(userId, passkeyId = UUID.randomUUID())
            saveLiveGrant(userId)
            newGrant(userId, passkeyId = removed, revokedAt = earlierRevokedAt, revokedBy = "CLIENT")
                .also { newToken(it, expirationDate = liveUntil) }

            val found = grants.findLiveIdsByPasskeyIdAt(removed, revokedAt)

            assertEquals(listOf(live), found)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByIdIn - Reads the grants it names, whatever state they are in`(database: Database) =
        withFixture(database) {
            val grants = repository<GrantRepository>()
            val userId = newUser()
            val live = saveLiveGrant(userId)
            val revokedEarlier = saveRevokedEarlierGrant(userId)
            saveLiveGrant(userId)

            val found = grants.findByIdIn(listOf(live, revokedEarlier)).mapNotNull(GrantEntity::id)

            assertEquals(setOf(live, revokedEarlier), found.toSet())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findLifetimesByIdIn - Reads the latest expiry among the tokens and the codes of each grant`(
        database: Database
    ) = withFixture(database) {
        val grants = repository<GrantRepository>()
        val userId = newUser()
        val exchanged = saveLiveGrant(userId).also {
            newToken(it, expirationDate = liveUntil.plusHours(1), type = "ID")
            newToken(it, expirationDate = null, type = "REFRESH")
            newCode(it, "grant-repository-test-lifetime-exchanged", exchangeDate = BASE_DATE)
        }
        val pending = newGrant(userId, clientId = clientId, audienceId = audienceId)
            .also { newCode(it, "grant-repository-test-lifetime-pending", expirationDate = liveUntil) }

        val lifetimes = grants.findLifetimesByIdIn(listOf(exchanged, pending)).associateBy { it.grantId }

        assertEquals(
            GrantLifetimeEntity(
                grantId = exchanged,
                tokenCount = 3,
                latestTokenExpirationDate = liveUntil.plusHours(1),
                unexpiringTokenCount = 1,
                latestCodeExpirationDate = BASE_DATE.plusMinutes(10)
            ),
            lifetimes[exchanged]
        )
        assertEquals(
            GrantLifetimeEntity(
                grantId = pending,
                tokenCount = 0,
                latestTokenExpirationDate = null,
                unexpiringTokenCount = 0,
                latestCodeExpirationDate = liveUntil
            ),
            lifetimes[pending]
        )
    }

    /** Asserts that [revokedEarlier] still carries the revocation it was saved with, and [lapsed] none. */
    private suspend fun GrantRepository.assertLeftAsTheyWere(revokedEarlier: UUID, lapsed: UUID) {
        val storedRevokedEarlier = findById(revokedEarlier)!!
        assertEquals(earlierRevokedAt, storedRevokedEarlier.revokedAt)
        assertEquals("CLIENT", storedRevokedEarlier.revokedBy)
        assertNull(storedRevokedEarlier.revokedById)
        assertNull(findById(lapsed)!!.revokedAt)
    }

    /** Saves a grant holding a token that has not expired at [revokedAt]. */
    private suspend fun RepositoryFixture.saveLiveGrant(
        userId: UUID?,
        clientId: String = this@GrantRepositoryTest.clientId,
        audienceId: String = this@GrantRepositoryTest.audienceId,
        grantType: String = "authorization_code",
        sessionId: UUID? = UUID.randomUUID(),
        actorGrantId: UUID? = null,
        passwordId: UUID? = null,
        passkeyId: UUID? = null
    ): UUID = newGrant(
        userId,
        clientId = clientId,
        audienceId = audienceId,
        grantType = grantType,
        sessionId = sessionId,
        actorGrantId = actorGrantId,
        passwordId = passwordId,
        passkeyId = passkeyId
    ).also { newToken(it, expirationDate = liveUntil) }

    /** Saves a grant revoked before [revokedAt], whose token would otherwise still be live. */
    private suspend fun RepositoryFixture.saveRevokedEarlierGrant(
        userId: UUID,
        actorGrantId: UUID? = null
    ): UUID = newGrant(
        userId,
        clientId = clientId,
        audienceId = audienceId,
        actorGrantId = actorGrantId,
        revokedAt = earlierRevokedAt,
        revokedBy = "CLIENT"
    ).also { newToken(it, expirationDate = liveUntil) }

    /** Saves a grant whose every token expired before [revokedAt]. */
    private suspend fun RepositoryFixture.saveLapsedGrant(
        userId: UUID,
        actorGrantId: UUID? = null
    ): UUID = newGrant(
        userId,
        clientId = clientId,
        audienceId = audienceId,
        actorGrantId = actorGrantId
    ).also {
        newToken(it, expirationDate = revokedAt.minusMinutes(1))
        newToken(it, expirationDate = revokedAt.minusHours(1), type = "REFRESH")
    }
}
