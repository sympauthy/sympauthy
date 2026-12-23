package com.sympauthy.data.lock

import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import com.sympauthy.platform.lock.LockKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * The stripes a named lock is taken over, and the one thing about them that is not in the Kotlin: that
 * `SELECT … FOR UPDATE` makes a second caller wait.
 *
 * It names [STRIPE_COUNT] across the layer boundary on purpose: the
 * constant and the rows the migration inserts are one fact, and this is where the two meet a database.
 */
class ObjectLockRepositoryTest {

    private val heldStripe = 17
    private val freeStripe = 42

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `The migration seeds one row per stripe`(database: Database) = withFixture(database) {
        assertEquals(LockKey.STRIPE_COUNT.toLong(), repository<ObjectLockRepository>().count())
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `lock - Answers the stripe it took`(database: Database) = withFixture(database) {
        assertEquals(heldStripe, repository<ObjectLockRepository>().lock(heldStripe))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `lock - Waits for the transaction holding that stripe, and for no other`(database: Database) =
        withFixture(database) {
            val locks = repository<ObjectLockRepository>()

            holding("SELECT id FROM object_locks WHERE id = $heldStripe FOR UPDATE") {
                coroutineScope {
                    val waiting = async(Dispatchers.IO) { locks.lock(heldStripe) }
                    val elsewhere = async(Dispatchers.IO) { locks.lock(freeStripe) }
                    holdOpen()

                    assertFalse(waiting.isCompleted, "The lock was handed out while another transaction held it.")
                    assertTrue(elsewhere.isCompleted, "A free stripe waited, so the wait was not about the stripe.")

                    rollback()
                    assertEquals(heldStripe, waiting.await())
                }
            }
        }
}
