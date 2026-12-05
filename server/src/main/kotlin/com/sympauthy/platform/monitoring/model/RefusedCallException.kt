package com.sympauthy.platform.monitoring.model

import java.time.Duration

/**
 * A call to [condition] its circuit breaker refused without making it, because the dependency kept failing.
 *
 * It is not a failure of the dependency: nothing was sent to it. What meets it fails as it would have failed had the
 * dependency failed, without waiting for it. See `docs/design/logging.md`.
 */
class RefusedCallException(
    val condition: Condition,
    /**
     * How long until the breaker lets a test call through, which is zero while the test call is in flight.
     */
    val retryAfter: Duration
) : RuntimeException("${condition.subject} is not called for now, after failing repeatedly.") {

    /**
     * [retryAfter] in whole seconds, rounded up, and never less than one: a caller told to retry in zero seconds
     * would retry while the test call is still in flight.
     */
    val retryAfterSeconds: Long
        get() = maxOf(1, retryAfter.seconds + if (retryAfter.nano > 0) 1 else 0)
}

/**
 * The refusal of a call that caused this failure, wherever it was wrapped on its way up, or null where no breaker
 * refused anything.
 */
fun Throwable.refusedCallOrNull(): RefusedCallException? =
    generateSequence(this) { it.cause }.filterIsInstance<RefusedCallException>().firstOrNull()
