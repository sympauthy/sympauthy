package com.sympauthy.data.flow.step.mfaenrollment

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * What the choice of a method to enroll records — when the second choice was skipped, and when the first was passed
 * over — keyed by the session it hangs off.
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

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateSecondChoiceSkippedDate - Sets the date on the row of the session alone`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionStepMfaEnrollmentRepository>()
            val session = newSession()
            val other = newSession()
            val skippedDate = BASE_DATE.plusMinutes(1)
            records.save(
                InteractiveFlowSessionStepMfaEnrollmentEntity(session.id!!, firstChoicePassedOverDate = BASE_DATE)
            )
            deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!)) }

            assertEquals(1, records.updateSecondChoiceSkippedDate(session.id!!, skippedDate))
            assertEquals(0, records.updateSecondChoiceSkippedDate(other.id!!, skippedDate))

            val record = records.findBySessionId(session.id!!)
            assertEquals(skippedDate, record?.secondChoiceSkippedDate)
            assertEquals(BASE_DATE, record?.firstChoicePassedOverDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateFirstChoicePassedOverDate - Sets and unsets the date on the row of the session`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionStepMfaEnrollmentRepository>()
            val session = newSession()
            records.save(InteractiveFlowSessionStepMfaEnrollmentEntity(session.id!!))
            deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!)) }

            assertEquals(1, records.updateFirstChoicePassedOverDate(session.id!!, BASE_DATE))
            assertEquals(BASE_DATE, records.findBySessionId(session.id!!)?.firstChoicePassedOverDate)

            assertEquals(1, records.updateFirstChoicePassedOverDate(session.id!!, null))
            assertNull(records.findBySessionId(session.id!!)?.firstChoicePassedOverDate)
        }
}
