package com.sympauthy.data.flow.step.consent

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * What the consent step records of what the end-user accepted: the scope array, which binds as an array in an insert
 * and in an update, and the deletion that withdraws it from one session alone.
 */
class InteractiveFlowSessionStepConsentRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trip the scopes the end-user accepted`(database: Database) = withFixture(database) {
        val records = repository<InteractiveFlowSessionStepConsentRepository>()
        val session = newSession()
        records.save(InteractiveFlowSessionStepConsentEntity(session.id!!, arrayOf("profile", "email"), BASE_DATE))
        deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!)) }

        val record = records.findBySessionId(session.id!!)

        assertArrayEquals(arrayOf("profile", "email"), record?.scopes)
        assertEquals(BASE_DATE, record?.acceptedAt)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateScopes - Replace the scopes of the session record alone, and answer 0 for a session holding none`(
        database: Database
    ) = withFixture(database) {
        val records = repository<InteractiveFlowSessionStepConsentRepository>()
        val session = newSession()
        val other = newSession()
        val withoutRecord = newSession()
        records.save(InteractiveFlowSessionStepConsentEntity(session.id!!, arrayOf("profile"), BASE_DATE))
        records.save(InteractiveFlowSessionStepConsentEntity(other.id!!, arrayOf("profile"), BASE_DATE))
        deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!, other.id!!)) }

        assertEquals(1, records.updateScopes(session.id!!, arrayOf("profile", "email"), BASE_DATE.plusMinutes(1)))
        assertEquals(0, records.updateScopes(withoutRecord.id!!, arrayOf("profile"), BASE_DATE))

        val record = records.findBySessionId(session.id!!)
        assertArrayEquals(arrayOf("profile", "email"), record?.scopes)
        assertEquals(BASE_DATE.plusMinutes(1), record?.acceptedAt)
        assertArrayEquals(arrayOf("profile"), records.findBySessionId(other.id!!)?.scopes)
        assertNull(records.findBySessionId(withoutRecord.id!!))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteBySessionId - Withdraw the record of the session alone`(database: Database) = withFixture(database) {
        val records = repository<InteractiveFlowSessionStepConsentRepository>()
        val session = newSession()
        val other = newSession()
        records.save(InteractiveFlowSessionStepConsentEntity(session.id!!, arrayOf("profile"), BASE_DATE))
        records.save(InteractiveFlowSessionStepConsentEntity(other.id!!, arrayOf("profile"), BASE_DATE))
        deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!, other.id!!)) }

        assertEquals(1, records.deleteBySessionId(session.id!!))

        assertNull(records.findBySessionId(session.id!!))
        assertArrayEquals(arrayOf("profile"), records.findBySessionId(other.id!!)?.scopes)
    }
}
