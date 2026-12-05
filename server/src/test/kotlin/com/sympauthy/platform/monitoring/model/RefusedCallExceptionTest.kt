package com.sympauthy.platform.monitoring.model

import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.test.assertEquals

class RefusedCallExceptionTest {

    @Test
    fun `retryAfterSeconds - Rounds a remainder of less than a millisecond up`() {
        val refused = RefusedCallException(Condition.Database, Duration.ofSeconds(1).plusNanos(400_000))

        assertEquals(2, refused.retryAfterSeconds)
    }

    @Test
    fun `retryAfterSeconds - Keeps a whole number of seconds`() {
        val refused = RefusedCallException(Condition.Database, Duration.ofSeconds(20))

        assertEquals(20, refused.retryAfterSeconds)
    }

    @Test
    fun `retryAfterSeconds - Answers one second while the test call is in flight`() {
        val refused = RefusedCallException(Condition.Database, Duration.ZERO)

        assertEquals(1, refused.retryAfterSeconds)
    }
}
