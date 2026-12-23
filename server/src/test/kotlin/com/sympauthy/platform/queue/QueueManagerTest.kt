package com.sympauthy.platform.queue

import com.sympauthy.data.queue.QueueItemEntity
import com.sympauthy.data.queue.QueueItemRepository
import io.mockk.CapturingSlot
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * Where an item is written, and when this instance is told to attempt it: the dates and the destinations nudged
 * are the manager's own arithmetic. When the nudge comes relative to the transaction writing the item is
 * [QueueManagerTransactionTest]'s.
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
}
