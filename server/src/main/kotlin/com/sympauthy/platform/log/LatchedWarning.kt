package com.sympauthy.platform.log

import java.util.concurrent.atomic.AtomicBoolean

/**
 * A WARN written the first time [warn] is called, and not again until [clear] is.
 *
 * Held beside the [logger] of what reports a state at every run while the state lasts, so the line is
 * written when the state is first met rather than at every run that meets it again. See
 * `docs/standards/logging-standard.md`.
 */
class LatchedWarning(
    @PublishedApi internal val logger: Logger
) {

    @PublishedApi
    internal val written = AtomicBoolean(false)

    /**
     * Write [message] at WARN unless it was written since the last [clear]; [message] is not evaluated where it is
     * not written.
     */
    inline fun warn(message: () -> String) {
        if (written.compareAndSet(false, true)) logger.warn(message)
    }

    /**
     * Let the next [warn] be written, once the state it reported no longer holds.
     */
    fun clear() {
        written.set(false)
    }
}
