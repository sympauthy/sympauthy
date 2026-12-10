package com.sympauthy.platform.queue

import java.time.Duration

/**
 * An item to write to the queue: of [kind] for [destination], carrying [payload], as [QueueItem] holds them.
 *
 * [maxAge] is how long the item stays worth delivering: an item whose next attempt would come later than that is
 * given up rather than reaching a recipient for whom it no longer means anything. Null where the item never stops
 * being worth delivering, which is then tried until it goes through.
 */
data class NewQueueItem(
    val destination: String,
    val kind: String,
    val payload: String,
    val maxAge: Duration?
)
