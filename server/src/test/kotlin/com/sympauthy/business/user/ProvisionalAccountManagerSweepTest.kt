package com.sympauthy.business.user

import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.bean
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.data.provider.ProviderUserInfoEntityId
import com.sympauthy.data.provider.ProviderUserInfoRepository
import com.sympauthy.data.user.UserRepository
import com.sympauthy.data.withFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * That the sweep collecting abandoned accounts deletes every row an account owns before the account, and
 * nothing of an account a flow promoted after the sweep selected it, against every dialect.
 *
 * A foreign key the sweep broke would abort the whole run rather than leave one row behind, and a promotion
 * it overran would make real an account it had already stripped; `docs/design/provisional-user.md` holds
 * both. Neither is a property of any one repository, so the sweep itself is what runs.
 */
class ProvisionalAccountManagerSweepTest {

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteAbandoned - Delete every row an abandoned account owns before the account`(database: Database) =
        withFixture(database) {
            val manager = database.bean<ProvisionalAccountManager>()
            val account = newAbandonedAccount("abandoned")

            manager.deleteAbandoned()

            assertNull(repository<UserRepository>().findById(account.userId))
            assertNull(repository<PasswordRepository>().findById(account.passwordId))
            assertNull(repository<CollectedClaimRepository>().findById(account.claimId))
            assertNull(repository<ProviderUserInfoRepository>().findById(account.linkId))
            assertNull(repository<TotpEnrollmentRepository>().findById(account.enrollmentId))
            assertNull(repository<PasskeyRepository>().findById(account.passkeyId))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteAbandoned - Delete no row of an account promoted since the select`(database: Database) =
        withFixture(database) {
            val manager = database.bean<ProvisionalAccountManager>()
            val account = newAbandonedAccount("promoted")

            holding(*promotionOf(account.userId)) {
                coroutineScope {
                    val sweep = async(Dispatchers.IO) { manager.deleteAbandoned() }
                    holdOpen()

                    assertFalse(sweep.isCompleted, "The sweep did not wait for the promotion holding the account.")

                    commit()
                    sweep.await()
                }
            }

            assertEquals(account.userId, repository<UserRepository>().findById(account.userId)?.id)
            assertEquals(account.passwordId, repository<PasswordRepository>().findById(account.passwordId)?.id)
            assertEquals(account.claimId, repository<CollectedClaimRepository>().findById(account.claimId)?.id)
            assertEquals(account.linkId, repository<ProviderUserInfoRepository>().findById(account.linkId)?.id)
            assertEquals(
                account.enrollmentId,
                repository<TotpEnrollmentRepository>().findById(account.enrollmentId)?.id
            )
            assertEquals(account.passkeyId, repository<PasskeyRepository>().findById(account.passkeyId)?.id)
        }

    /**
     * Saves a provisional account owning a row in every table the sweep deletes from, then deletes the session
     * signing it up, so the sweep reads the account as abandoned. [tag] keeps its claim and its link apart from
     * another case's.
     */
    private suspend fun RepositoryFixture.newAbandonedAccount(tag: String): AbandonedAccount {
        val sessionId = newSession().id!!
        val userId = newUser(sessionId = sessionId)
        val account = AbandonedAccount(
            userId = userId,
            passwordId = newPassword(userId, sessionId = sessionId),
            claimId = newClaim(userId, "email", "$tag@sweep.test", sessionId = sessionId),
            linkId = newProviderLink("provider-sweep-$tag", userId, "subject-sweep", sessionId = sessionId),
            enrollmentId = newTotpEnrollment(userId, sessionId = sessionId),
            passkeyId = newPasskey(userId, sessionId = sessionId)
        )
        repository<InteractiveFlowSessionRepository>().deleteById(sessionId)
        return account
    }

    /** What a promotion commits of the account [userId]: every row it owns made permanent, the account last. */
    private fun promotionOf(userId: UUID) = arrayOf(
        "UPDATE passwords SET session_id = NULL WHERE user_id = '$userId'",
        "UPDATE collected_claims SET session_id = NULL WHERE user_id = '$userId'",
        "UPDATE provider_user_info SET session_id = NULL WHERE user_id = '$userId'",
        "UPDATE totp_enrollments SET session_id = NULL WHERE user_id = '$userId'",
        "UPDATE passkeys SET session_id = NULL WHERE user_id = '$userId'",
        "UPDATE users SET session_id = NULL WHERE id = '$userId'"
    )

    private class AbandonedAccount(
        val userId: UUID,
        val passwordId: UUID,
        val claimId: UUID,
        val linkId: ProviderUserInfoEntityId,
        val enrollmentId: UUID,
        val passkeyId: UUID
    )
}
