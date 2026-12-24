package com.sympauthy.data.consent

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.LocalDateTime
import java.util.*

/**
 * The paging and counting queries [ConsentRepository] declares as raw SQL.
 *
 * That the composite order is total — two consents sharing a `consented_at` are separated by the
 * primary key, so pages of one walk every row exactly once — compiles either way and fails only
 * against a database. So does the optional subject: an absent one is bound as a null the driver has
 * to type, and the `COALESCE` is what gives it a single typed usage.
 */
class ConsentRepositoryTest {

    private val audienceId = "consent-repository-test"
    private val providerId = "consent-repository-test-provider"
    private val otherProviderId = "consent-repository-test-other-provider"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trip the scope array`(database: Database) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val id = saveConsent(newUser(), BASE_DATE, scopes = arrayOf("openid", "profile", "email"))

        val stored = consents.findById(id)

        assertNotNull(stored)
        assertArrayEquals(arrayOf("openid", "profile", "email"), stored!!.scopes)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trip an empty scope array`(database: Database) = withFixture(database) {
        val id = saveConsent(newUser(), BASE_DATE, scopes = emptyArray())

        val stored = repository<ConsentRepository>().findById(id)

        assertNotNull(stored)
        assertArrayEquals(emptyArray<String>(), stored!!.scopes)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNull - Order by consent date`(database: Database) = withFixture(database) {
        val audience = seedAudience()

        val page = readWholeAudience()

        assertEquals(audience.consentIds.take(2), page.take(2))
        assertEquals(audience.consentIds.subList(2, 4).toSet(), page.drop(2).toSet())
    }

    /**
     * The tiebreak is asserted as determinism rather than as a direction: a dialect collates a `uuid` as
     * unsigned bytes and Kotlin compares it signed, so naming which of the tied pair comes first would
     * pin a collation this query does not care about. What it needs is that the pair does not swap.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNull - Break a tied consent date on the identifier, so two reads agree`(
        database: Database
    ) = withFixture(database) {
        seedAudience()

        assertEquals(4, readWholeAudience().size)
        assertEquals(readWholeAudience(), readWholeAudience())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNull - Walking pages of one yields every consent exactly once`(
        database: Database
    ) =
        withFixture(database) {
            seedAudience()
            val consents = repository<ConsentRepository>()

            val walked = (0 until 4).flatMap { offset ->
                consents.findActiveByAudienceIdAndClientIdIsNull(audienceId, limit = 1, offset = offset).map { it.id!! }
            }

            assertEquals(readWholeAudience(), walked)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNull - Exclude revoked consents`(database: Database) =
        withFixture(database) {
        val audience = seedAudience()

        val page = repository<ConsentRepository>()
            .findActiveByAudienceIdAndClientIdIsNull(audienceId, limit = 10, offset = 0)

        assertFalse(page.any { it.userId == audience.userIds[4] })
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNull - Return nothing past the last page`(database: Database) =
        withFixture(database) {
        seedAudience()

        val page = repository<ConsentRepository>()
            .findActiveByAudienceIdAndClientIdIsNull(audienceId, limit = 2, offset = 4)

        assertEquals(emptyList<UUID>(), page.map { it.id!! })
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `countActiveByAudienceIdAndClientIdIsNull - Count the rows the pages walk`(database: Database) =
        withFixture(database) {
        seedAudience()

        val count = repository<ConsentRepository>().countActiveByAudienceIdAndClientIdIsNull(audienceId)

        assertEquals(4L, count)
        assertEquals(readWholeAudience().size.toLong(), count)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNullAndProvider - Keep only the users linked to the provider`(
        database: Database
    ) =
        withFixture(database) {
            val audience = seedAudience()

            val page = repository<ConsentRepository>().findActiveByAudienceIdAndClientIdIsNullAndProvider(
                audienceId = audienceId,
                providerId = providerId,
                subject = null,
                limit = 10,
                offset = 0
            )

            assertEquals(listOf(audience.userIds[1], audience.userIds[2]), page.map { it.userId })
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNullAndProvider - Narrow to the account bearing the subject`(
        database: Database
    ) =
        withFixture(database) {
            val audience = seedAudience()

            val page = repository<ConsentRepository>().findActiveByAudienceIdAndClientIdIsNullAndProvider(
                audienceId = audienceId,
                providerId = providerId,
                subject = "subject-2",
                limit = 10,
                offset = 0
            )

            assertEquals(listOf(audience.userIds[2]), page.map { it.userId })
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdIsNullAndProvider - Page the filtered rows in the same order`(
        database: Database
    ) =
        withFixture(database) {
            val audience = seedAudience()
            val consents = repository<ConsentRepository>()

            val walked = (0 until 2).flatMap { offset ->
                consents.findActiveByAudienceIdAndClientIdIsNullAndProvider(
                    audienceId = audienceId,
                    providerId = providerId,
                    subject = null,
                    limit = 1,
                    offset = offset
                ).map { it.userId }
            }

            assertEquals(listOf(audience.userIds[1], audience.userIds[2]), walked)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `countActiveByAudienceIdAndClientIdIsNullAndProvider - Count the rows the filtered pages walk`(
        database: Database
    ) =
        withFixture(database) {
            seedAudience()
            val consents = repository<ConsentRepository>()

            val withoutSubject =
                consents.countActiveByAudienceIdAndClientIdIsNullAndProvider(audienceId, providerId, null)
            val withSubject =
                consents.countActiveByAudienceIdAndClientIdIsNullAndProvider(audienceId, providerId, "subject-2")

            assertEquals(2L, withoutSubject)
            assertEquals(1L, withSubject)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trip the scopes the person gave`(database: Database) = withFixture(database) {
        val id = saveConsent(
            newUser(), BASE_DATE, scopes = arrayOf("profile", "email"), userConsentedScopes = arrayOf("email")
        )

        val stored = repository<ConsentRepository>().findById(id)

        assertArrayEquals(arrayOf("email"), stored!!.userConsentedScopes)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientId - Keep the consent of the audience and the one of a client apart`(
        database: Database
    ) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val userId = newUser()
        val audienceConsent = saveConsent(userId, BASE_DATE)
        val clientConsent = saveConsent(userId, BASE_DATE, clientId = PARTNER_CLIENT_ID)
        saveConsent(newUser(), BASE_DATE, clientId = "consent-repository-test-other-partner")

        val ofAudience = consents.findActiveByAudienceIdAndClientIdIsNull(audienceId, limit = 10, offset = 0)
        val ofClient = consents.findActiveByAudienceIdAndClientId(audienceId, PARTNER_CLIENT_ID, limit = 10, offset = 0)

        assertEquals(listOf(audienceConsent), ofAudience.map { it.id!! })
        assertEquals(listOf(clientConsent), ofClient.map { it.id!! })
        assertEquals(1L, consents.countActiveByAudienceIdAndClientIdIsNull(audienceId))
        assertEquals(1L, consents.countActiveByAudienceIdAndClientId(audienceId, PARTNER_CLIENT_ID))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findActiveByAudienceIdAndClientIdAndProvider - Keep only the consents of the client asked for`(
        database: Database
    ) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val userId = newUser()
        saveConsent(userId, BASE_DATE)
        val clientConsent = saveConsent(userId, BASE_DATE, clientId = PARTNER_CLIENT_ID)
        newProviderLink(providerId, userId, "subject-partner")

        val page = consents.findActiveByAudienceIdAndClientIdAndProvider(
            audienceId = audienceId,
            clientId = PARTNER_CLIENT_ID,
            providerId = providerId,
            subject = null,
            limit = 10,
            offset = 0
        )

        assertEquals(listOf(clientConsent), page.map { it.id!! })
        assertEquals(
            1L,
            consents.countActiveByAudienceIdAndClientIdAndProvider(audienceId, PARTNER_CLIENT_ID, providerId, null)
        )
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateScopes - Replace the scopes of an active consent, keeping its id and when it was given`(
        database: Database
    ) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val id = saveConsent(newUser(), BASE_DATE, scopes = arrayOf("profile"))
        val updatedAt = BASE_DATE.plusDays(1)

        val updated = consents.updateScopes(
            id, arrayOf("profile", "email"), arrayOf("email"), "consent-repository-test-other-client", updatedAt
        )

        val stored = consents.findById(id)!!
        assertEquals(1, updated)
        assertArrayEquals(arrayOf("profile", "email"), stored.scopes)
        assertArrayEquals(arrayOf("email"), stored.userConsentedScopes)
        assertEquals("consent-repository-test-other-client", stored.promptedByClientId)
        assertEquals(BASE_DATE, stored.consentedAt)
        assertEquals(updatedAt, stored.updatedAt)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateScopes - Leave a revoked consent as it was`(database: Database) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val id = saveConsent(newUser(), BASE_DATE, revokedAt = BASE_DATE.plusDays(1), scopes = arrayOf("profile"))

        val updated = consents.updateScopes(id, arrayOf("email"), emptyArray(), "client", BASE_DATE.plusDays(2))

        assertEquals(0, updated)
        assertArrayEquals(arrayOf("profile"), consents.findById(id)!!.scopes)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateRevokedAt - Revoke the consent and count the row`(database: Database) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val userId = newUser()
        val revokedById = newUser()
        val id = saveConsent(userId, BASE_DATE)
        val revokedAt = BASE_DATE.plusDays(3)

        val updated = consents.updateRevokedAt(id, revokedAt, "administrator", revokedById)

        val stored = consents.findById(id)
        assertEquals(1, updated)
        assertEquals(revokedAt, stored?.revokedAt)
        assertEquals("administrator", stored?.revokedBy)
        assertEquals(revokedById, stored?.revokedById)
        assertNull(consents.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateRevokedAt - Leave a consent already revoked as its first revocation recorded it`(
        database: Database
    ) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val userId = newUser()
        val firstRevokedById = newUser()
        val secondRevokedById = newUser()
        val id = saveConsent(userId, BASE_DATE)
        val firstRevokedAt = BASE_DATE.plusDays(1)
        consents.updateRevokedAt(id, firstRevokedAt, "ADMIN", firstRevokedById)

        val updated = consents.updateRevokedAt(id, BASE_DATE.plusDays(2), "USER", secondRevokedById)

        val stored = consents.findById(id)
        assertEquals(0, updated)
        assertEquals(firstRevokedAt, stored?.revokedAt)
        assertEquals("ADMIN", stored?.revokedBy)
        assertEquals(firstRevokedById, stored?.revokedById)
    }

    /**
     * Five users, of which the first has no provider link at all, the next two are linked to [providerId]
     * under distinct subjects, and the fourth is linked to another provider. Their consents are ordered by
     * date except for the third and fourth, which share one so the identifier tiebreak is exercised, and the
     * fifth is revoked.
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findDistinctPromptedByClientIdsOfActive - Read each client that prompted an active consent once`(
        database: Database
    ) = withFixture(database) {
        val consents = repository<ConsentRepository>()
        val clientId = "consent-repository-test-client"
        val otherClientId = "consent-repository-test-other-client"
        val revokedClientId = "consent-repository-test-revoked-client"
        saveConsent(newUser(), BASE_DATE, promptedByClientId = clientId)
        saveConsent(newUser(), BASE_DATE, promptedByClientId = clientId)
        saveConsent(newUser(), BASE_DATE, promptedByClientId = otherClientId)
        saveConsent(newUser(), BASE_DATE, revokedAt = BASE_DATE.plusDays(1), promptedByClientId = revokedClientId)

        val clientIds = consents.findDistinctPromptedByClientIdsOfActive()

        assertEquals(1, clientIds.count { it == clientId })
        assertTrue(otherClientId in clientIds)
        assertFalse(revokedClientId in clientIds)
    }

    private suspend fun RepositoryFixture.seedAudience(): SeededAudience {
        val userIds = (0 until 5).map { newUser() }
        val consentIds = listOf(
            saveConsent(userIds[0], BASE_DATE),
            saveConsent(userIds[1], BASE_DATE.plusMinutes(1)),
            saveConsent(userIds[2], BASE_DATE.plusMinutes(2)),
            saveConsent(userIds[3], BASE_DATE.plusMinutes(2)),
            saveConsent(userIds[4], BASE_DATE.plusMinutes(3), revokedAt = BASE_DATE.plusMinutes(4))
        )
        newProviderLink(providerId, userIds[1], "subject-1")
        newProviderLink(providerId, userIds[2], "subject-2")
        newProviderLink(otherProviderId, userIds[3], "subject-3")
        newProviderLink(providerId, userIds[4], "subject-4")
        return SeededAudience(userIds, consentIds)
    }

    private class SeededAudience(val userIds: List<UUID>, val consentIds: List<UUID>)

    private suspend fun RepositoryFixture.readWholeAudience(): List<UUID> = repository<ConsentRepository>()
        .findActiveByAudienceIdAndClientIdIsNull(audienceId, limit = 10, offset = 0)
        .map { it.id!! }

    private suspend fun RepositoryFixture.saveConsent(
        userId: UUID,
        consentedAt: LocalDateTime,
        revokedAt: LocalDateTime? = null,
        scopes: Array<String> = arrayOf("profile"),
        promptedByClientId: String = "consent-repository-test-client",
        clientId: String? = null,
        userConsentedScopes: Array<String> = emptyArray()
    ): UUID {
        val consents = repository<ConsentRepository>()
        return consents.save(
            ConsentEntity(
                userId = userId,
                audienceId = audienceId,
                clientId = clientId,
                promptedByClientId = promptedByClientId,
                scopes = scopes,
                userConsentedScopes = userConsentedScopes,
                consentedAt = consentedAt,
                updatedAt = consentedAt,
                revokedAt = revokedAt
            )
        ).id!!.also { id -> deleteOnEnd { consents.deleteById(id) } }
    }

    private companion object {
        const val PARTNER_CLIENT_ID = "consent-repository-test-partner"
    }
}
