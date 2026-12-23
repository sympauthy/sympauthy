package com.sympauthy.data.flow.step.passwordreset

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The progress of a password reset, whose new password is stored as empty binary columns until it is chosen: the
 * empty array the database standard spells an absent `bytea` with, and the bytes an update writes over it.
 */
class InteractiveFlowSessionStepPasswordResetRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Store a reset no password was chosen for yet as empty binary columns`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionStepPasswordResetRepository>()
            val session = newSession()

            saveRecord(session.id!!, userId = null)

            val stored = records.findBySessionId(session.id!!)
            assertNotNull(stored)
            assertEquals("person@example.com", stored!!.login)
            assertNull(stored.userId)
            assertEquals(BASE_DATE, stored.requestedDate)
            assertEquals(0, stored.salt.size)
            assertEquals(0, stored.hashedPassword.size)
            assertNull(stored.passwordChosenDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `update - Round-trip the code proven and the password chosen`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionStepPasswordResetRepository>()
            val session = newSession()
            val userId = newUser()
            saveRecord(session.id!!, userId = userId)

            records.update(
                InteractiveFlowSessionStepPasswordResetEntity(
                    sessionId = session.id!!,
                    login = "person@example.com",
                    userId = userId,
                    requestedDate = BASE_DATE,
                    codeProvenDate = BASE_DATE.plusMinutes(1),
                    salt = byteArrayOf(1, 2, 3),
                    hashedPassword = byteArrayOf(4, 5, 6),
                    passwordChosenDate = BASE_DATE.plusMinutes(2)
                )
            )

            val stored = records.findBySessionId(session.id!!)!!
            assertEquals(userId, stored.userId)
            assertEquals(BASE_DATE.plusMinutes(1), stored.codeProvenDate)
            assertArrayEquals(byteArrayOf(1, 2, 3), stored.salt)
            assertArrayEquals(byteArrayOf(4, 5, 6), stored.hashedPassword)
            assertEquals(BASE_DATE.plusMinutes(2), stored.passwordChosenDate)
        }

    private suspend fun RepositoryFixture.saveRecord(sessionId: UUID, userId: UUID?) {
        val records = repository<InteractiveFlowSessionStepPasswordResetRepository>()
        records.save(
            InteractiveFlowSessionStepPasswordResetEntity(
                sessionId = sessionId,
                login = "person@example.com",
                userId = userId,
                requestedDate = BASE_DATE
            )
        )
        deleteOnEnd { records.deleteBySessionIdIn(listOf(sessionId)) }
    }
}
