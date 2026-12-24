package com.sympauthy.it

import org.junit.jupiter.api.Assertions.assertTrue
import java.time.Duration

/**
 * A retry and a quiet period, each thirty seconds, a second for the job ending the quiet period, and a breaker
 * refusing calls on the way.
 */
val AWAIT_LIMIT: Duration = Duration.ofSeconds(90)
val AWAIT_INTERVAL: Duration = Duration.ofMillis(500)

/** Waits until [condition] holds, failing with [message] after [AWAIT_LIMIT]. */
fun await(message: () -> String = { "not reached within $AWAIT_LIMIT" }, condition: () -> Boolean) {
    val deadline = System.nanoTime() + AWAIT_LIMIT.toNanos()
    while (!condition()) {
        assertTrue(System.nanoTime() < deadline, message)
        Thread.sleep(AWAIT_INTERVAL.toMillis())
    }
}
