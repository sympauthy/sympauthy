package com.sympauthy.data.sharedsignals

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The verification events each client last asked of its stream: recorded where the interval has passed, and left as
 * they were where it has not, in one statement per dialect.
 */
class StreamVerificationRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `recordIfDue - Records a client's first request`(database: Database) = withFixture(database) {
        val verifications = repository<StreamVerificationRepository>()
        val clientId = newClientId()
        deleteOnEnd { verifications.deleteById(clientId) }

        assertEquals(1, verifications.recordIfDue(clientId, BASE_DATE, BASE_DATE.minusSeconds(60)))

        assertEquals(BASE_DATE, verifications.findById(clientId)?.requestDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `recordIfDue - Records a request once the interval has passed`(database: Database) = withFixture(database) {
        val verifications = repository<StreamVerificationRepository>()
        val clientId = newClientId()
        deleteOnEnd { verifications.deleteById(clientId) }
        verifications.recordIfDue(clientId, BASE_DATE, BASE_DATE.minusSeconds(60))
        val later = BASE_DATE.plusSeconds(61)

        assertEquals(1, verifications.recordIfDue(clientId, later, later.minusSeconds(60)))

        assertEquals(later, verifications.findById(clientId)?.requestDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `recordIfDue - Leaves a request within the interval unrecorded`(database: Database) = withFixture(database) {
        val verifications = repository<StreamVerificationRepository>()
        val clientId = newClientId()
        deleteOnEnd { verifications.deleteById(clientId) }
        verifications.recordIfDue(clientId, BASE_DATE, BASE_DATE.minusSeconds(60))
        val soon = BASE_DATE.plusSeconds(30)

        assertEquals(0, verifications.recordIfDue(clientId, soon, soon.minusSeconds(60)))

        assertEquals(BASE_DATE, verifications.findById(clientId)?.requestDate)
    }

    private fun newClientId() = "client-${UUID.randomUUID()}"
}
