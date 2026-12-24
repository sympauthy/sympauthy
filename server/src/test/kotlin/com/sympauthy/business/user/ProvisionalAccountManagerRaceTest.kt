package com.sympauthy.business.user

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.data.Database
import com.sympauthy.data.bean
import com.sympauthy.data.withFixture
import com.sympauthy.platform.lock.LockKey
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * That two flows promoting one identity take turns, and that the second of them refuses.
 *
 * The winner is driven by hand over a connection of its own — its lock taken, its rows made
 * committed, its transaction left open — because nothing else proves the serialisation. Two
 * promotions racing freely prove nothing: whichever ran second would find the first committed and
 * refuse. What has to be seen is the loser reaching the lock, waiting there, and answering against
 * what the winner committed once it lets go.
 *
 * Both halves run against every dialect, for the reason `docs/design/provisional-user.md` gives.
 */
class ProvisionalAccountManagerRaceTest {

    /** The address both accounts are signing up with, and the value the key over it folds. */
    private val email = "provisional-account-manager-race@example.com"

    private val providerId = "provider-provisional-account-manager-race"
    private val subject = "subject-provisional-account-manager-race"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `promote - Wait for the promotion holding the identifier claim, then refuse`(database: Database) =
        withFixture(database) {
            val manager = database.bean<ProvisionalAccountManager>()
            val winnerSession = newSession().id!!
            val winnerId = newUser(sessionId = winnerSession)
            newClaim(winnerId, "email", email, sessionId = winnerSession)
            val loserSession = newSession().id!!
            val loserId = newUser(sessionId = loserSession)
            newClaim(loserId, "email", email, sessionId = loserSession)

            val stripe = LockKey.IdentifierValue(email).stripe
            holding(
                "SELECT id FROM object_locks WHERE id = $stripe FOR UPDATE",
                "UPDATE collected_claims SET session_id = NULL WHERE user_id = '$winnerId'"
            ) {
                val session = ongoingSession(loserSession, loserId)
                coroutineScope {
                    val loser = async(Dispatchers.IO) { runCatching { manager.promote(session) } }
                    holdOpen()

                    assertFalse(loser.isCompleted, "The promotion did not wait for the one holding the value.")

                    commit()
                    val refusal = loser.await().exceptionOrNull()

                    assertInstanceOf(BusinessException::class.java, refusal)
                    assertEquals("user.promote.identifier_taken", (refusal as BusinessException).detailsId)
                }
            }
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `promote - Wait for the promotion holding the provider identity, then refuse`(database: Database) =
        withFixture(database) {
            val manager = database.bean<ProvisionalAccountManager>()
            val winnerSession = newSession().id!!
            val winnerId = newUser(sessionId = winnerSession)
            newProviderLink(providerId, winnerId, subject, sessionId = winnerSession)
            val loserSession = newSession().id!!
            val loserId = newUser(sessionId = loserSession)
            newProviderLink(providerId, loserId, subject, sessionId = loserSession)

            val stripe = LockKey.ProviderSubject(providerId, subject).stripe
            holding(
                "SELECT id FROM object_locks WHERE id = $stripe FOR UPDATE",
                "UPDATE provider_user_info SET session_id = NULL WHERE user_id = '$winnerId'"
            ) {
                val session = ongoingSession(loserSession, loserId)
                coroutineScope {
                    val loser = async(Dispatchers.IO) { runCatching { manager.promote(session) } }
                    holdOpen()

                    assertFalse(loser.isCompleted, "The promotion did not wait for the one holding the subject.")

                    commit()
                    val refusal = loser.await().exceptionOrNull()

                    assertInstanceOf(BusinessException::class.java, refusal)
                    assertEquals("user.promote.provider_subject_taken", (refusal as BusinessException).detailsId)
                    assertEquals(providerId, refusal.values["providerId"])
                }
            }
        }

    private fun ongoingSession(sessionId: UUID, userId: UUID) = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { this@mockk.userId } returns userId
    }
}
