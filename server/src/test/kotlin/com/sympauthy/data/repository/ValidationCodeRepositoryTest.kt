package com.sympauthy.data.repository

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.model.ValidationCodeEntity
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.LocalDateTime
import java.util.*

/**
 * The code sent to prove a medium, whose `reasons` is an array column and whose two deletes take a
 * collection of identifiers.
 *
 * Every code belongs to a session and no two of a session's codes share a value: `session_id` is
 * `NOT NULL` and `(session_id, code)` unique.
 */
class ValidationCodeRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the reason array`(database: Database) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val session = newSession()
        val id = saveCode(userId, session.id!!, reasons = arrayOf("EMAIL_CLAIM", "RESET_PASSWORD"))

        val stored = codes.findById(id)

        assertNotNull(stored)
        assertArrayEquals(arrayOf("EMAIL_CLAIM", "RESET_PASSWORD"), stored!!.reasons)
        assertEquals("EMAIL", stored.media)
        assertEquals(BASE_DATE, stored.creationDate)
        assertEquals(session.id, stored.sessionId)
        assertNull(stored.validationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionId - Returns the codes of the session`(database: Database) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val session = newSession()
        val other = newSession()
        val id = saveCode(userId, session.id!!)
        saveCode(userId, other.id!!)

        val found = codes.findBySessionId(session.id!!)

        assertEquals(listOf(id), found.map { it.id!! })
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionIdAndMedia - Narrows the session codes to one medium`(database: Database) =
        withFixture(database) {
            val codes = repository<ValidationCodeRepository>()
            val userId = newUser()
            val session = newSession()
            val byEmail = saveCode(userId, session.id!!, media = "EMAIL")
            saveCode(userId, session.id!!, media = "PHONE_NUMBER", code = "654321")

            val found = codes.findBySessionIdAndMedia(session.id!!, "EMAIL")

            assertEquals(listOf(byEmail), found.map { it.id!! })
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `insertUnlessCodeHeld - Stores a code the session does not hold and round-trips the row`(
        database: Database
    ) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val session = newSession()

        val inserted = insertCode(userId, session.id!!, resendDate = BASE_DATE.plusMinutes(1))

        assertEquals(1, inserted)
        val stored = codes.findBySessionIdAndCode(session.id!!, "123456")
        assertNotNull(stored)
        assertEquals(userId, stored!!.userId)
        assertEquals("EMAIL", stored.media)
        assertArrayEquals(arrayOf("EMAIL_CLAIM", "RESET_PASSWORD"), stored.reasons)
        assertEquals("person@example.test", stored.recipient)
        assertEquals(BASE_DATE, stored.creationDate)
        assertEquals(BASE_DATE.plusMinutes(1), stored.resendDate)
        assertEquals(BASE_DATE.plusMinutes(10), stored.expirationDate)
        assertNull(stored.validationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `insertUnlessCodeHeld - Answers zero for a code the session already holds, rather than raising`(
        database: Database
    ) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val session = newSession()
        val held = saveCode(userId, session.id!!, media = "PHONE_NUMBER")

        val inserted = insertCode(userId, session.id!!)

        assertEquals(0, inserted)
        assertEquals(listOf(held), codes.findBySessionId(session.id!!).map { it.id!! })
        assertEquals("PHONE_NUMBER", codes.findById(held)!!.media)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `insertUnlessCodeHeld - Stores a code another session already holds`(database: Database) =
        withFixture(database) {
            val userId = newUser()
            val session = newSession()
            saveCode(userId, newSession().id!!)

            assertEquals(1, insertCode(userId, session.id!!))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByIds - Removes every code named and counts them`(database: Database) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val session = newSession()
        val deleted = saveCode(userId, session.id!!, code = "100001")
        val alsoDeleted = saveCode(userId, session.id!!, code = "100002")
        val kept = saveCode(userId, session.id!!, code = "100003")

        val count = codes.deleteByIds(listOf(deleted, alsoDeleted))

        assertEquals(2, count)
        assertNull(codes.findById(deleted))
        assertNull(codes.findById(alsoDeleted))
        assertNotNull(codes.findById(kept))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteBySessionIdIn - Removes the codes of every session and counts them`(database: Database) =
        withFixture(database) {
            val codes = repository<ValidationCodeRepository>()
            val userId = newUser()
            val session = newSession()
            val otherSession = newSession()
            val keptSession = newSession()
            val deleted = saveCode(userId, session.id!!)
            val alsoDeleted = saveCode(userId, otherSession.id!!)
            val kept = saveCode(userId, keptSession.id!!)

            val count = codes.deleteBySessionIdIn(listOf(session.id!!, otherSession.id!!))

            assertEquals(2, count)
            assertNull(codes.findById(deleted))
            assertNull(codes.findById(alsoDeleted))
            assertNotNull(codes.findById(kept))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByUserIdAndSessionId - Removes the codes the account was sent in the session and counts them`(
        database: Database
    ) = withFixture(database) {
        val codes = repository<ValidationCodeRepository>()
        val userId = newUser()
        val otherUserId = newUser()
        val session = newSession()
        val otherSession = newSession()
        val deleted = saveCode(userId, session.id!!)
        val keptForAnotherAccount = saveCode(otherUserId, session.id!!, code = "654321")
        val keptInAnotherSession = saveCode(userId, otherSession.id!!)

        val count = codes.deleteByUserIdAndSessionId(userId, session.id!!)

        assertEquals(1, count)
        assertNull(codes.findById(deleted))
        assertNotNull(codes.findById(keptForAnotherAccount))
        assertNotNull(codes.findById(keptInAnotherSession))
    }

    /** Inserts [code] for [sessionId] through the statement under test, deleting what it stored once the test ends. */
    private suspend fun RepositoryFixture.insertCode(
        userId: UUID,
        sessionId: UUID,
        code: String = "123456",
        resendDate: LocalDateTime? = null
    ): Int {
        val codes = repository<ValidationCodeRepository>()
        deleteOnEnd {
            codes.findBySessionIdAndCode(sessionId, code)?.id?.let { codes.deleteByIds(listOf(it)) }
        }
        return codes.insertUnlessCodeHeld(
            code = code,
            userId = userId,
            media = "EMAIL",
            reasons = arrayOf("EMAIL_CLAIM", "RESET_PASSWORD"),
            recipient = "person@example.test",
            sessionId = sessionId,
            creationDate = BASE_DATE,
            resendDate = resendDate,
            expirationDate = BASE_DATE.plusMinutes(10)
        )
    }

    private suspend fun RepositoryFixture.saveCode(
        userId: UUID,
        sessionId: UUID,
        media: String = "EMAIL",
        reasons: Array<String> = arrayOf("EMAIL_CLAIM"),
        code: String = "123456"
    ): UUID {
        val codes = repository<ValidationCodeRepository>()
        return codes.save(
            ValidationCodeEntity(
                code = code,
                userId = userId,
                media = media,
                reasons = reasons,
                recipient = "person@example.test",
                sessionId = sessionId,
                creationDate = BASE_DATE,
                resendDate = null,
                expirationDate = BASE_DATE.plusMinutes(10)
            )
        ).id!!.also { id -> deleteOnEnd { codes.deleteByIds(listOf(id)) } }
    }
}
