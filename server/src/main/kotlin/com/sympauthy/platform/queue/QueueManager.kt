package com.sympauthy.platform.queue

import com.sympauthy.data.queue.QueueItemEntity
import com.sympauthy.data.queue.QueueItemRepository
import com.sympauthy.platform.database.currentConnectionOrNull
import io.micronaut.data.connection.ConnectionSynchronization
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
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
     * Write an item of [kind] for [destination], carrying [payload] and worth delivering for [maxAge], as
     * [enqueueAll] writes one.
     */
    suspend fun enqueue(destination: String, kind: String, payload: String, maxAge: Duration?) {
        enqueueAll(listOf(NewQueueItem(destination = destination, kind = kind, payload = payload, maxAge = maxAge)))
    }

    /**
     * Write [newItems] in the transaction the caller runs in, and have this instance attempt each whose destination
     * is [attempted on a nudge][QueueDelivery.nudges] as soon as that transaction has committed.
     *
     * A caller writes them inside the transaction of the change they report: a change that rolls back takes its
     * items with it, and one that commits leaves them to be delivered by whichever instance looks next, should this
     * one die before it attempts them. A caller outside a transaction commits the items on its own.
     *
     * The attempts are given when the transaction's connection closes, which it does once it has committed or rolled
     * back; after a rollback, they find nothing.
     *
     * Their dates are read off the database's clock, the one every instance's claim compares them with, once for
     * them all.
     */
    suspend fun enqueueAll(newItems: List<NewQueueItem>) {
        if (newItems.isEmpty()) return
        val now = queueItemRepository.now()
        val entities = newItems.map {
            QueueItemEntity(
                destination = it.destination,
                kind = it.kind,
                payload = it.payload,
                creationDate = now,
                expirationDate = it.maxAge?.let(now::plus),
                nextAttemptDate = now
            )
        }
        val nudged = queueItemRepository.saveAll(entities).toList()
            .map(queueItemMapper::toQueueItem)
            .filter { queueDelivery.nudges(it.destination) }
        if (nudged.isEmpty()) return
        val connection = currentConnectionOrNull()
        if (connection == null) {
            nudged.forEach(queueDelivery::nudge)
        } else {
            connection.registerSynchronization(object : ConnectionSynchronization {
                override fun afterClosed() {
                    nudged.forEach(queueDelivery::nudge)
                }
            })
        }
    }
}
