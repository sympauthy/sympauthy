package com.sympauthy.platform.queue

import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.bean
import com.sympauthy.data.queue.QueueItemRepository
import com.sympauthy.data.withFixture
import io.micronaut.transaction.annotation.Transactional
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Duration
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

/**
 * When this instance is told to attempt an item, against a real transaction of every dialect: what is under test
 * is when the database lets the queue know the change it reports has ended, which a double would decide by itself.
 */
@ExtendWith(MockKExtension::class)
class QueueManagerTransactionTest {

    private val destination = "queue-manager-transaction-test"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `enqueue - Nudge once the transaction writing the item has committed`(database: Database) =
        withFixture(database) {
            val nudges = Nudges()
            val writer = database.bean<TransactionalQueueWriter>()

            val id = writer.writeThen(manager(nudges), destination, payload()) { nudges.bodyReturned = true }
            deleteOnEnd { repository<QueueItemRepository>().deleteById(id) }

            assertEquals(listOf(id to true), nudges.received, "The nudge came before the transaction ended.")
            assertNotNull(repository<QueueItemRepository>().findById(id))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `enqueue - Take the item back with a transaction that rolls back`(database: Database) =
        withFixture(database) {
            val nudges = Nudges()
            val writer = database.bean<TransactionalQueueWriter>()

            assertThrows<IllegalStateException> {
                writer.writeThen(manager(nudges), destination, payload()) { error("the change failed") }
            }

            // The nudge comes all the same, and finds nothing to take.
            val (id, _) = nudges.received.single()
            assertNull(repository<QueueItemRepository>().findById(id))
        }

    private fun payload() = """{"test":"${UUID.randomUUID()}"}"""

    private fun RepositoryFixture.manager(nudges: Nudges): QueueManager {
        val delivery = mockk<QueueDelivery>()
        every { delivery.nudges(any()) } answers { firstArg<String>() == destination }
        every { delivery.nudge(match { it.destination == destination }) } answers {
            nudges.received.add(firstArg<QueueItem>().id to nudges.bodyReturned)
        }
        return QueueManager(
            queueItemRepository = repository(),
            queueItemMapper = QueueItemMapper(),
            queueDelivery = delivery
        )
    }

    /**
     * Every item nudged, beside whether the transaction's body had returned by then.
     */
    private class Nudges {
        val received = CopyOnWriteArrayList<Pair<UUID, Boolean>>()

        @Volatile
        var bodyReturned = false
    }
}

/**
 * A change writing an item and then going on, in one transaction.
 *
 * It is a bean rather than a method of the test because what is under test is the transaction the container
 * wraps the write in, and nothing a test body does opens one.
 */
@Singleton
open class TransactionalQueueWriter(
    private val queueItemRepository: QueueItemRepository
) {

    @Transactional
    open suspend fun writeThen(manager: QueueManager, destination: String, payload: String, rest: () -> Unit): UUID {
        manager.enqueue(destination, "a_kind", payload, maxAge = Duration.ofMinutes(10))
        val id = queueItemRepository.findAll().toList().single { it.payload == payload }.id!!
        rest()
        return id
    }
}
