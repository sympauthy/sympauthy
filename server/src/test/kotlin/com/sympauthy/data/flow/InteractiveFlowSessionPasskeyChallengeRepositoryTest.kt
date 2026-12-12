package com.sympauthy.data.flow

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * A session's challenge is consumed only while it is still the one a ceremony verified against, a binary column
 * compared as a whole.
 */
class InteractiveFlowSessionPasskeyChallengeRepositoryTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteBySessionIdAndChallenge - Consumes the challenge only while it is still the one verified`(
        database: Database
    ) = withFixture(database) {
        val challenges = repository<InteractiveFlowSessionPasskeyChallengeRepository>()
        val session = newSession()
        val issued = byteArrayOf(1, 2, 3)
        challenges.save(InteractiveFlowSessionPasskeyChallengeEntity(session.id!!, issued, BASE_DATE))
        deleteOnEnd { challenges.deleteBySessionIdIn(listOf(session.id!!)) }

        assertArrayEquals(issued, challenges.findBySessionId(session.id!!)?.challenge)
        assertEquals(0, challenges.deleteBySessionIdAndChallenge(session.id!!, byteArrayOf(9)))
        assertEquals(1, challenges.deleteBySessionIdAndChallenge(session.id!!, issued))
        assertNull(challenges.findBySessionId(session.id!!))
    }
}
