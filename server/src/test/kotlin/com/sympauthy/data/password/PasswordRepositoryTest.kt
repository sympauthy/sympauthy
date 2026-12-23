package com.sympauthy.data.password

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/** The salt and the hash a password is stored as, both bound as bytes, and the promotion out of a session. */
class PasswordRepositoryTest {

    private val salt = byteArrayOf(1, 2, 3, 4)
    private val hashedPassword = byteArrayOf(9, 8, 7, 6, 5)

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the salt and the hash`(database: Database) = withFixture(database) {
        val passwords = repository<PasswordRepository>()
        val userId = newUser()
        val id = newPassword(userId, salt = salt, hashedPassword = hashedPassword)

        val stored = passwords.findById(id)

        assertNotNull(stored)
        assertArrayEquals(salt, stored!!.salt)
        assertArrayEquals(hashedPassword, stored.hashedPassword)
        assertEquals(userId, stored.userId)
        assertEquals(BASE_DATE, stored.creationDate)
        assertNull(stored.expirationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes the passwords of that session and no other`(database: Database) =
        withFixture(database) {
            val passwords = repository<PasswordRepository>()
            val session = newSession()
            val otherSession = newSession()
            val userId = newUser(sessionId = session.id)
            val otherUserId = newUser(sessionId = otherSession.id)
            val promoted = newPassword(userId, sessionId = session.id)
            val untouched = newPassword(otherUserId, sessionId = otherSession.id)

            assertEquals(1, passwords.clearSessionId(userId, session.id!!))

            assertNull(passwords.findById(promoted)?.sessionId)
            assertEquals(otherSession.id, passwords.findById(untouched)?.sessionId)
        }
}
