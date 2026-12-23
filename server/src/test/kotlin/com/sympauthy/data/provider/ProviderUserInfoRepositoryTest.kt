package com.sympauthy.data.provider

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The link between a user and a provider, whose key is the only [io.micronaut.data.annotation.EmbeddedId]
 * in the model — two columns the entity names through explicit [io.micronaut.data.annotation.MappedProperty]
 * rather than through the naming strategy every other entity relies on, and which an insert and an update both
 * have to address by — and the promotion out of a session, written as raw SQL.
 */
class ProviderUserInfoRepositoryTest {

    private val providerId = "provider-user-info-repository-test"
    private val otherProviderId = "provider-user-info-repository-test-other"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the row under its embedded key`(database: Database) = withFixture(database) {
        val userId = newUser()

        val id = newProviderLink(providerId, userId, subject = "123456789012345678")

        val stored = repository<ProviderUserInfoRepository>().findByProviderIdAndUserId(providerId, userId)

        assertEquals(id, stored?.id)
        assertEquals("123456789012345678", stored?.subject)
        assertEquals(BASE_DATE, stored?.linkDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `update - Write the row its embedded key names, and no other link of the account`(database: Database) =
        withFixture(database) {
            val links = repository<ProviderUserInfoRepository>()
            val userId = newUser()
            newProviderLink(providerId, userId, subject = "subject-updated")
            newProviderLink(otherProviderId, userId, subject = "subject-untouched")
            val fetchedAt = BASE_DATE.plusMonths(2)

            links.update(
                links.findByProviderIdAndUserId(providerId, userId)!!.copy(fetchDate = fetchedAt, name = "Ada")
            )

            val updated = links.findByProviderIdAndUserId(providerId, userId)
            assertEquals(fetchedAt, updated?.fetchDate)
            assertEquals("Ada", updated?.name)
            assertEquals(BASE_DATE, updated?.linkDate)
            val untouched = links.findByProviderIdAndUserId(otherProviderId, userId)
            assertEquals(BASE_DATE, untouched?.fetchDate)
            assertNull(untouched?.name)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes the links of that session and no other`(database: Database) =
        withFixture(database) {
            val links = repository<ProviderUserInfoRepository>()
            val session = newSession()
            val otherSession = newSession()
            val userId = newUser(sessionId = session.id)
            val otherUserId = newUser(sessionId = otherSession.id)
            newProviderLink(providerId, userId, subject = "subject-promoted", sessionId = session.id)
            newProviderLink(providerId, otherUserId, subject = "subject-untouched", sessionId = otherSession.id)

            assertEquals(1, links.clearSessionId(userId, session.id!!))

            assertNull(links.findByProviderIdAndUserId(providerId, userId)?.sessionId)
            assertEquals(otherSession.id, links.findByProviderIdAndUserId(providerId, otherUserId)?.sessionId)
        }
}
