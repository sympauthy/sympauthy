package com.sympauthy.data.user

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * The account, through the statements [UserRepository] writes as raw SQL: the dates that only move forward,
 * the read a session finds its own provisional account through, the select of abandoned accounts and the
 * promotion — and the empty list a derived read is handed when no account is named.
 */
class UserRepositoryTest {

    private val status = "user-repository-test-enabled"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `advanceLastAuthenticationDate - Writes the first date and leaves the other date alone`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val id = newUser(status = status)

            assertEquals(1, users.advanceLastAuthenticationDate(id, BASE_DATE))

            val stored = users.findById(id)
            assertEquals(BASE_DATE, stored?.lastAuthenticationDate)
            assertNull(stored?.lastRefreshDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `advanceLastAuthenticationDate - Moves to a later date and refuses an earlier one`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val id = newUser(status = status)
            val later = BASE_DATE.plusMinutes(2)
            users.advanceLastAuthenticationDate(id, BASE_DATE)

            assertEquals(1, users.advanceLastAuthenticationDate(id, later))
            assertEquals(0, users.advanceLastAuthenticationDate(id, BASE_DATE))

            assertEquals(later, users.findById(id)?.lastAuthenticationDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `advanceLastRefreshDate - Writes the first date and leaves the other date alone`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val id = newUser(status = status)

            assertEquals(1, users.advanceLastRefreshDate(id, BASE_DATE))

            val stored = users.findById(id)
            assertEquals(BASE_DATE, stored?.lastRefreshDate)
            assertNull(stored?.lastAuthenticationDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `advanceLastRefreshDate - Moves to a later date and refuses an earlier one`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val id = newUser(status = status)
            val later = BASE_DATE.plusMinutes(2)
            users.advanceLastRefreshDate(id, BASE_DATE)

            assertEquals(1, users.advanceLastRefreshDate(id, later))
            assertEquals(0, users.advanceLastRefreshDate(id, BASE_DATE))

            assertEquals(later, users.findById(id)?.lastRefreshDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `advanceLastAuthenticationDate - Leaves the dates of an account still being signed up alone`(
        database: Database
    ) = withFixture(database) {
        val users = repository<UserRepository>()
        val id = newUser(status = status, sessionId = newSession().id)

        assertEquals(0, users.advanceLastAuthenticationDate(id, BASE_DATE))
        assertEquals(0, users.advanceLastRefreshDate(id, BASE_DATE))

        val stored = users.findById(id)
        assertNull(stored?.lastAuthenticationDate)
        assertNull(stored?.lastRefreshDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByIdInListAndSessionIdIsNull - Returns nothing when the list is empty`(database: Database) =
        withFixture(database) {
            newUser(status = status)

            assertTrue(repository<UserRepository>().findByIdInListAndSessionIdIsNull(emptyList()).isEmpty())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByIdVisibleInSession - Returns the account the session is signing up`(database: Database) =
        withFixture(database) {
            val session = newSession()
            val id = newUser(status = status, sessionId = session.id)

            assertEquals(id, repository<UserRepository>().findByIdVisibleInSession(id, session.id!!)?.id)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByIdVisibleInSession - Returns a committed account to any session`(database: Database) =
        withFixture(database) {
            val session = newSession()
            val id = newUser(status = status)

            assertEquals(id, repository<UserRepository>().findByIdVisibleInSession(id, session.id!!)?.id)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByIdVisibleInSession - Hides the account another session is signing up`(database: Database) =
        withFixture(database) {
            val owning = newSession()
            val other = newSession()
            val id = newUser(status = status, sessionId = owning.id)

            assertNull(repository<UserRepository>().findByIdVisibleInSession(id, other.id!!))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findAbandoned - Finds the account whose session is gone`(database: Database) = withFixture(database) {
        val users = repository<UserRepository>()
        val session = newSession()
        val ongoing = newSession()
        val abandoned = newUser(status = status, sessionId = session.id)
        val stillSigningUp = newUser(status = status, sessionId = ongoing.id)
        val committed = newUser(status = status)
        repository<InteractiveFlowSessionRepository>().deleteByIds(listOf(session.id!!))

        val found = users.findAbandoned().map { it.id!! }

        assertTrue(found.contains(abandoned))
        assertTrue(!found.contains(stillSigningUp))
        assertTrue(!found.contains(committed))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findAbandoned - Skips an account a session still refers to`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val session = newSession()
            val userId = newUser(status = status, sessionId = session.id)
            newSession(userId = userId)
            repository<InteractiveFlowSessionRepository>().deleteByIds(listOf(session.id!!))

            assertTrue(!users.findAbandoned().map { it.id!! }.contains(userId))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findAbandoned - Skips an account a grant names`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val session = newSession()
            val userId = newUser(status = status, sessionId = session.id)
            newGrant(userId)
            repository<InteractiveFlowSessionRepository>().deleteByIds(listOf(session.id!!))

            assertTrue(!users.findAbandoned().map { it.id!! }.contains(userId))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes that account of that session and no other`(database: Database) =
        withFixture(database) {
            val users = repository<UserRepository>()
            val session = newSession()
            val otherSession = newSession()
            val promoted = newUser(status = status, sessionId = session.id)
            // A second account of the same session: only the one named is promoted, so an account the
            // uniqueness re-check never saw cannot ride along with the one it did.
            val sibling = newUser(status = status, sessionId = session.id)
            val untouched = newUser(status = status, sessionId = otherSession.id)

            assertEquals(1, users.clearSessionId(promoted, session.id!!))

            assertNull(users.findById(promoted)?.sessionId)
            assertEquals(session.id, users.findById(sibling)?.sessionId)
            assertEquals(otherSession.id, users.findById(untouched)?.sessionId)
        }
}
