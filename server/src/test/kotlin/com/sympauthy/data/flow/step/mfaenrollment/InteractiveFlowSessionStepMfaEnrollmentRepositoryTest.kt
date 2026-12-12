package com.sympauthy.data.flow.step.mfaenrollment

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * The one fact the choice of a method to enroll records — when the second choice was skipped — keyed by the session
 * it hangs off.
 */
class InteractiveFlowSessionStepMfaEnrollmentRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionId - Finds the skip of the session, and none of another`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionStepMfaEnrollmentRepository>()
            val session = newSession()
            val other = newSession()
            records.save(InteractiveFlowSessionStepMfaEnrollmentEntity(session.id!!, BASE_DATE))
            deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!)) }

            assertEquals(BASE_DATE, records.findBySessionId(session.id!!)?.secondChoiceSkippedDate)
            assertNull(records.findBySessionId(other.id!!))
        }
}
