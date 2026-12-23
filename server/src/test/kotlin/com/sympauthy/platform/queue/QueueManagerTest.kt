package com.sympauthy.platform.queue

import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.bean
import com.sympauthy.data.queue.QueueItemEntity
import com.sympauthy.data.queue.QueueItemRepository
import com.sympauthy.data.withFixture
import io.micronaut.transaction.annotation.Transactional
import io.mockk.CapturingSlot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Duration
import java.time.LocalDateTime
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Where an item is written, and when this instance is told to attempt it.
 *
 * The parameterized cases run against a real transaction of every dialect: what is under test there is when the
 * database lets the queue know the change it reports has ended, which a double would decide by itself. The dates
 * and the destinations nudged are the manager's own arithmetic, and are tested on doubles.
 */
@ExtendWith(MockKExtension::class)
class QueueManagerTest {

    @MockK
    lateinit var queueItemRepository: QueueItemRepository

    @MockK
    lateinit var queueDelivery: QueueDelivery

    private val destination = "queue-manager-test"

    private val now = LocalDateTime.of(2026, 1, 1, 12, 0, 0)

    @Test
    fun `enqueue - Nudge at once an item written outside any transaction, due now and expiring after its age`() =
        runTest {
            val saved = stubSave()
            every { queueDelivery.nudges(destination) } returns true
            every { queueDelivery.nudge(any()) } just runs

            mockedManager().enqueue(destination, "a_kind", "{}", Duration.ofMinutes(10))

            val stored = saved.captured.single()
            assertEquals(destination, stored.destination)
            assertEquals("a_kind", stored.kind)
            assertEquals(now, stored.creationDate)
            assertEquals(now, stored.nextAttemptDate)
            assertEquals(now.plusMinutes(10), stored.expirationDate)
            verify { queueDelivery.nudge(match { it.id == stored.id }) }
        }

    @Test
    fun `enqueueAll - Write every item at one date, nudging only those of a destination attempted on a nudge`() =
        runTest {
            val polled = "$destination-polled"
            val saved = stubSave()
            every { queueDelivery.nudges(destination) } returns true
            every { queueDelivery.nudges(polled) } returns false
            every { queueDelivery.nudge(any()) } just runs

            mockedManager().enqueueAll(
                listOf(
                    NewQueueItem(destination, "a_kind", "{}", maxAge = null),
                    NewQueueItem(polled, "a_kind", "{}", maxAge = Duration.ofMinutes(10))
                )
            )

            val (nudged, unnudged) = saved.captured
            assertEquals(listOf(now, now), saved.captured.map { it.creationDate })
            assertNull(nudged.expirationDate)
            assertEquals(now.plusMinutes(10), unnudged.expirationDate)
            coVerify(exactly = 1) { queueItemRepository.now() }
            verify(exactly = 1) { queueDelivery.nudge(any()) }
            verify { queueDelivery.nudge(match { it.id == nudged.id }) }
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `enqueue - Nudges once the transaction writing the item has committed`(database: Database) =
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
    fun `enqueue - Takes the item back with a transaction that rolls back`(database: Database) =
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

    private fun mockedManager() = QueueManager(queueItemRepository, QueueItemMapper(), queueDelivery)

    /** Has the repository answer [now] for the database's clock, and save every item it is handed under an id. */
    private fun stubSave(): CapturingSlot<List<QueueItemEntity>> {
        val saved = slot<List<QueueItemEntity>>()
        coEvery { queueItemRepository.now() } returns now
        every { queueItemRepository.saveAll(capture(saved)) } answers {
            saved.captured.onEach { it.id = UUID.randomUUID() }.asFlow()
        }
        return saved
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
