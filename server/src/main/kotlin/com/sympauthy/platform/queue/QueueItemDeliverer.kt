package com.sympauthy.platform.queue


/**
 * Delivers the items written for the [destinations] it offers, which [QueueDelivery] hands it one at a time.
 *
 * What an item's payload holds, and how the destination's answer reads as a [DeliveryAttempt], are the deliverer's
 * alone; when an item is attempted, retried, held or given up at its expiry is the queue's.
 */
interface QueueItemDeliverer {

    /**
     * The destinations this delivers to, each as an item is written for it and the queue's metrics record it.
     */
    val destinations: Set<String>

    /**
     * Every kind of item this delivers, the set the queue's metrics are recorded under. An item of another kind is
     * one a previous build wrote, and is counted under none.
     */
    val kinds: Set<String>

    /**
     * Whether an item is attempted as soon as the commit that wrote it returns, rather than left to the next poll.
     */
    val attemptsOnNudge: Boolean
        get() = true

    /**
     * Whether an item written for [destination] is this deliverer's to attempt: one of its [destinations], or one
     * the configuration offered when the item was written and no longer does, which [attempt] then gives up.
     */
    fun owns(destination: String): Boolean = destination in destinations

    /**
     * Whether the items of [destination] are attempted now. The items of one that is not are attempted by nobody,
     * neither moved nor retried, and given up as they expire.
     */
    fun isAttempting(destination: String): Boolean

    /**
     * Attempt [item], which this instance holds, and say how the attempt ended.
     *
     * Throws nothing but a cancellation: a failure is answered as the [DeliveryAttempt] it amounts to, and reported
     * by the deliverer where it is a dependency's.
     */
    suspend fun attempt(item: QueueItem): DeliveryAttempt
}
