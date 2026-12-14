package com.sympauthy.data.flow

import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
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

/**
 * The versioned optimistic-concurrency updates on [InteractiveFlowSessionRepository].
 *
 * Beyond the compare-and-swap semantics (affected-row count `1` vs `0`, version increment), this
 * exercises the array columns `steps` and `completed_steps` bound as parameters inside a raw
 * `@Query`, and `error_values` written through the derived
 * [InteractiveFlowSessionRepository.updateError], the way
 * `docs/standards/data-layer-code-standard.md` has a `json` column written.
 */
class InteractiveFlowSessionRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the flow type, the step arrays, the ui_locales and the error values`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val session = newSession(
                steps = arrayOf("SIGN_IN", "MFA_CHALLENGE"),
                flowType = "MFA_ENROLLMENT",
                uiLocales = arrayOf("fr-CA", "fr", "en")
            )

            val stored = sessions.findById(session.id!!)

            assertNotNull(stored)
            assertArrayEquals(arrayOf("SIGN_IN", "MFA_CHALLENGE"), stored!!.steps)
            assertArrayEquals(emptyArray<String>(), stored.completedSteps)
            assertArrayEquals(arrayOf("fr-CA", "fr", "en"), stored.uiLocales)
            assertEquals("MFA_ENROLLMENT", stored.flowType)
            assertEquals(BASE_DATE, stored.sessionDate)
            assertEquals(0L, stored.version)
            assertNull(stored.errorValues)
        }

    /**
     * `CURRENT_TIMESTAMP` is the database's clock, not the JVM's, so the two sessions are dated a year
     * either side of now rather than around [BASE_DATE].
     */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findExpired - Returns the sessions whose expiration has passed`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val now = LocalDateTime.now()
            val expired = newSession(expirationDate = now.minusYears(1))
            val ongoing = newSession(expirationDate = now.plusYears(1))

            val found = sessions.findExpired().map { it.id }

            assertTrue(found.contains(expired.id))
            assertTrue(!found.contains(ongoing.id))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateSteps - Binds the array, applies at the expected version and increments it`(
        database: Database
    ) = withFixture(database) {
        val sessions = repository<InteractiveFlowSessionRepository>()
        val session = newSession()

        val updated = sessions.updateSteps(
            id = session.id!!,
            steps = arrayOf("SIGN_IN", "MFA_CHALLENGE"),
            expectedVersion = 0
        )

        assertEquals(1, updated)
        val reloaded = sessions.findById(session.id!!)!!
        assertArrayEquals(arrayOf("SIGN_IN", "MFA_CHALLENGE"), reloaded.steps)
        assertEquals(1L, reloaded.version)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateSteps - A stale expected version affects no rows and leaves the row untouched`(
        database: Database
    ) = withFixture(database) {
        val sessions = repository<InteractiveFlowSessionRepository>()
        val session = newSession()
        sessions.updateSteps(session.id!!, arrayOf("MFA_CHALLENGE"), expectedVersion = 0)

        val updated = sessions.updateSteps(
            id = session.id!!,
            steps = arrayOf("SIGN_IN"),
            expectedVersion = 0
        )

        assertEquals(0, updated)
        val reloaded = sessions.findById(session.id!!)!!
        assertArrayEquals(arrayOf("MFA_CHALLENGE"), reloaded.steps)
        assertEquals(1L, reloaded.version)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateCompletedSteps - Binds the array and increments the version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val session = newSession()

            val updated = sessions.updateCompletedSteps(
                id = session.id!!,
                completedSteps = arrayOf("SIGN_IN"),
                expectedVersion = 0
            )

            assertEquals(1, updated)
            val reloaded = sessions.findById(session.id!!)!!
            assertArrayEquals(arrayOf("SIGN_IN"), reloaded.completedSteps)
            assertEquals(1L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateError - The derived write binds and round-trips the json values`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val session = newSession()

            sessions.updateError(
                id = session.id!!,
                errorDate = BASE_DATE.plusMinutes(1),
                errorDetailsId = "some.error",
                errorDescriptionId = "some.description",
                errorValues = mapOf("key" to "value")
            )

            val reloaded = sessions.findById(session.id!!)!!
            assertEquals(BASE_DATE.plusMinutes(1), reloaded.errorDate)
            assertEquals("some.error", reloaded.errorDetailsId)
            assertEquals("some.description", reloaded.errorDescriptionId)
            assertEquals(mapOf("key" to "value"), reloaded.errorValues)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `failIfOngoing - Bumps the version while ongoing and refuses once terminal`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            assertEquals(1, sessions.failIfOngoing(id))
            assertEquals(1L, sessions.findById(id)!!.version)

            sessions.updateCompleteDate(id, BASE_DATE.plusMinutes(2), expectedVersion = 1)
            assertEquals(0, sessions.failIfOngoing(id))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateUserId - Applies against the user foreign key and increments the version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val userId = newUser()
            val session = newSession()

            val updated = sessions.updateUserId(
                id = session.id!!,
                userId = userId,
                signedUp = true,
                expectedVersion = 0
            )

            assertEquals(1, updated)
            val reloaded = sessions.findById(session.id!!)!!
            assertEquals(userId, reloaded.userId)
            assertTrue(reloaded.signedUp)
            assertEquals(1L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateMfaPassedDate - Applies at the expected version and increments it`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            val updated = sessions.updateMfaPassedDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 0)

            assertEquals(1, updated)
            val reloaded = sessions.findById(id)!!
            assertEquals(BASE_DATE.plusMinutes(1), reloaded.mfaPassedDate)
            assertEquals(1L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateCompleteDate - Completes the session at the expected version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            val updated = sessions.updateCompleteDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 0)

            assertEquals(1, updated)
            val reloaded = sessions.findById(id)!!
            assertEquals(BASE_DATE.plusMinutes(1), reloaded.completeDate)
            assertEquals(1L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateCancelDate - Cancels the session at the expected version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            val updated = sessions.updateCancelDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 0)

            assertEquals(1, updated)
            val reloaded = sessions.findById(id)!!
            assertEquals(BASE_DATE.plusMinutes(1), reloaded.cancelDate)
            assertEquals(1L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateMfaPassedDate - A stale expected version never mutates the row`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            val updated = sessions.updateMfaPassedDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 99)

            assertEquals(0, updated)
            val reloaded = sessions.findById(id)!!
            assertNull(reloaded.mfaPassedDate)
            assertEquals(0L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findDistinctInitiatingClientIds - Reads each client the stored sessions were started for once`(
        database: Database
    ) = withFixture(database) {
        val sessions = repository<InteractiveFlowSessionRepository>()
        val clientId = "interactive-flow-session-repository-test-client"
        val otherClientId = "interactive-flow-session-repository-test-other-client"
        newSession(initiatingClientId = clientId)
        newSession(initiatingClientId = clientId)
        newSession(initiatingClientId = otherClientId)
        newSession(initiatingClientId = null)

        val clientIds = sessions.findDistinctInitiatingClientIds()

        assertEquals(1, clientIds.count { it == clientId })
        assertTrue(otherClientId in clientIds)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByIds - Removes every session named and counts them`(database: Database) = withFixture(database) {
        val sessions = repository<InteractiveFlowSessionRepository>()
        val deleted = newSession().id!!
        val alsoDeleted = newSession().id!!
        val kept = newSession().id!!

        val count = sessions.deleteByIds(listOf(deleted, alsoDeleted))

        assertEquals(2, count)
        assertNull(sessions.findById(deleted))
        assertNull(sessions.findById(alsoDeleted))
        assertNotNull(sessions.findById(kept))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateStepsAndCompletedSteps - Binds both arrays and increments the version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val session = newSession()

            val updated = sessions.updateStepsAndCompletedSteps(
                id = session.id!!,
                steps = arrayOf("SIGN_IN", "CLAIMS"),
                completedSteps = arrayOf("SIGN_IN"),
                expectedVersion = 0
            )

            assertEquals(1, updated)
            val reloaded = sessions.findById(session.id!!)!!
            assertArrayEquals(arrayOf("SIGN_IN", "CLAIMS"), reloaded.steps)
            assertArrayEquals(arrayOf("SIGN_IN"), reloaded.completedSteps)
            assertEquals(1L, reloaded.version)
            assertEquals(0, sessions.updateStepsAndCompletedSteps(session.id!!, emptyArray(), emptyArray(), 0))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `unsetUserId - Unsets the user, the sign-up and the second factor, and increments the version`(
        database: Database
    ) = withFixture(database) {
        val sessions = repository<InteractiveFlowSessionRepository>()
        val userId = newUser()
        val id = newSession().id!!
        sessions.updateUserId(id = id, userId = userId, signedUp = true, expectedVersion = 0)
        sessions.updateMfaPassedDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 1)

        val updated = sessions.unsetUserId(id, expectedVersion = 2)

        assertEquals(1, updated)
        val reloaded = sessions.findById(id)!!
        assertNull(reloaded.userId)
        assertFalse(reloaded.signedUp)
        assertNull(reloaded.mfaPassedDate)
        assertEquals(3L, reloaded.version)
        assertEquals(0, sessions.unsetUserId(id, expectedVersion = 2))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `unsetMfaPassedDate - Unsets the date at the expected version and increments it`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!
            sessions.updateMfaPassedDate(id, BASE_DATE.plusMinutes(1), expectedVersion = 0)

            val updated = sessions.unsetMfaPassedDate(id, expectedVersion = 1)

            assertEquals(1, updated)
            val reloaded = sessions.findById(id)!!
            assertNull(reloaded.mfaPassedDate)
            assertEquals(2L, reloaded.version)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateReopenedStep - Sets and unsets the step at the expected version`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!

            assertEquals(1, sessions.updateReopenedStep(id, InteractiveFlowStep.CLAIMS.name, expectedVersion = 0))
            assertEquals(InteractiveFlowStep.CLAIMS.name, sessions.findById(id)!!.reopenedStep)

            assertEquals(1, sessions.updateReopenedStep(id, null, expectedVersion = 1))
            val reloaded = sessions.findById(id)!!
            assertNull(reloaded.reopenedStep)
            assertEquals(2L, reloaded.version)
            assertEquals(0, sessions.updateReopenedStep(id, null, expectedVersion = 1))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updatePasskeyUsable - Writes while ongoing, leaves the version, refuses once terminal`(database: Database) =
        withFixture(database) {
            val sessions = repository<InteractiveFlowSessionRepository>()
            val id = newSession().id!!
            assertNull(sessions.findById(id)!!.passkeyUsable)

            assertEquals(1, sessions.updatePasskeyUsable(id, false))
            val reloaded = sessions.findById(id)!!
            assertEquals(false, reloaded.passkeyUsable)
            assertEquals(0L, reloaded.version)

            sessions.updateCompleteDate(id, BASE_DATE.plusMinutes(2), expectedVersion = 0)
            assertEquals(0, sessions.updatePasskeyUsable(id, true))
            assertEquals(false, sessions.findById(id)!!.passkeyUsable)
        }
}
