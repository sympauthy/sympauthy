package com.sympauthy.platform.queue

import com.sympauthy.data.queue.QueueItemEntity
import com.sympauthy.data.queue.QueueItemRepository
import com.sympauthy.platform.database.currentConnectionOrNull
import io.micronaut.data.connection.ConnectionSynchronization
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration

/**
 * Where an item is written, together with the change it reports, for [QueueDelivery] to deliver once that change
 * has committed. What the queue promises is `docs/design/delivery.md`.
 */
@Singleton
class QueueManager(
    @Inject private val queueItemRepository: QueueItemRepository,
    @Inject private val queueItemMapper: QueueItemMapper,
    @Inject private val queueDelivery: QueueDelivery
) {

    /**
     * Write an item of [kind] for [destination], carrying [payload], in the transaction the caller runs in, and have
     * this instance attempt it as soon as that transaction has committed.
     *
     * A caller writes it inside the transaction of the change the item reports: a change that rolls back takes its
     * item with it, and one that commits leaves the item to be delivered by whichever instance looks next, should
     * this one die before it attempts it. A caller outside a transaction commits the item on its own.
     *
     * The attempt is given when the transaction's connection closes, which it does once it has committed or rolled
     * back; after a rollback, it finds nothing.
     *
     * [maxAge] is how long the item stays worth delivering: an item whose next attempt would come later than that is
     * given up rather than reaching a recipient for whom it no longer means anything. Null where the item never
     * stops being worth delivering, which is then tried until it goes through.
     *
     * Its dates are read off the database's clock, the one every instance's claim compares them with.
     */
    suspend fun enqueue(destination: String, kind: String, payload: String, maxAge: Duration?) {
        val now = queueItemRepository.now()
        val entity = QueueItemEntity(
            destination = destination,
            kind = kind,
            payload = payload,
            creationDate = now,
            expirationDate = maxAge?.let(now::plus),
            nextAttemptDate = now
        )
        val item = queueItemMapper.toQueueItem(queueItemRepository.save(entity))
        val connection = currentConnectionOrNull()
        if (connection == null) {
            queueDelivery.nudge(item)
        } else {
            connection.registerSynchronization(object : ConnectionSynchronization {
                override fun afterClosed() {
                    queueDelivery.nudge(item)
                }
            })
        }
    }
}
