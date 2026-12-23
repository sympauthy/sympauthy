package com.sympauthy.data.mfa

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

/**
 * The TOTP secret, bound as bytes, and the statements the repository writes as raw SQL: the accounts holding a
 * confirmed enrollment, the confirmation, and the promotion out of a session.
 */
class TotpEnrollmentRepositoryTest {

    private val secret = byteArrayOf(11, 22, 33, 44, 55)

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the secret and leaves it unconfirmed`(database: Database) = withFixture(database) {
        val enrollments = repository<TotpEnrollmentRepository>()
        val userId = newUser()
        val id = newTotpEnrollment(userId, secret = secret)

        val stored = enrollments.findById(id)

        assertNotNull(stored)
        assertArrayEquals(secret, stored!!.secret)
        assertEquals(userId, stored.userId)
        assertEquals(BASE_DATE, stored.creationDate)
        assertNull(stored.confirmedDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findConfirmedUserIdsByUserIdIn - Answers each account among them holding a confirmed enrollment once`(
        database: Database
    ) = withFixture(database) {
        val enrollments = repository<TotpEnrollmentRepository>()
        val confirmedUserId = newUser()
        val pendingUserId = newUser()
        val elsewhereUserId = newUser()
        newTotpEnrollment(confirmedUserId, confirmedDate = BASE_DATE.plusMinutes(1))
        newTotpEnrollment(confirmedUserId, confirmedDate = BASE_DATE.plusMinutes(2))
        newTotpEnrollment(pendingUserId)
        newTotpEnrollment(elsewhereUserId, confirmedDate = BASE_DATE.plusMinutes(1))

        assertEquals(
            listOf(confirmedUserId),
            enrollments.findConfirmedUserIdsByUserIdIn(listOf(confirmedUserId, pendingUserId, newUser()))
        )
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `confirm - Confirms the enrollment and releases it from its session`(database: Database) =
        withFixture(database) {
            val enrollments = repository<TotpEnrollmentRepository>()
            val userId = newUser()
            val id = newTotpEnrollment(userId, enrollingSessionId = newSession().id)
            val confirmedAt = BASE_DATE.plusMinutes(1)

            enrollments.confirm(id, confirmedAt)

            val stored = enrollments.findById(id)
            assertEquals(confirmedAt, stored?.confirmedDate)
            assertNull(stored?.enrollingSessionId)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes the enrollments of that session, confirmed or not`(database: Database) =
        withFixture(database) {
            val enrollments = repository<TotpEnrollmentRepository>()
            val session = newSession()
            val otherSession = newSession()
            val userId = newUser(sessionId = session.id)
            val otherUserId = newUser(sessionId = otherSession.id)
            val confirmed = newTotpEnrollment(userId, confirmedDate = BASE_DATE, sessionId = session.id)
            val pending = newTotpEnrollment(userId, sessionId = session.id)
            val untouched = newTotpEnrollment(otherUserId, sessionId = otherSession.id)

            assertEquals(2, enrollments.clearSessionId(userId, session.id!!))

            assertNull(enrollments.findById(confirmed)?.sessionId)
            assertEquals(BASE_DATE, enrollments.findById(confirmed)?.confirmedDate)
            assertNull(enrollments.findById(pending)?.sessionId)
            assertEquals(otherSession.id, enrollments.findById(untouched)?.sessionId)
        }
}
