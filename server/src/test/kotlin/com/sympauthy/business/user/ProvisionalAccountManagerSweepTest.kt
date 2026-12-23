package com.sympauthy.business.user

import com.sympauthy.data.Database
import com.sympauthy.data.bean
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.password.PasswordRepository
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
            val sessionId = newSession().id!!
            val userId = newUser(sessionId = sessionId)
            val passwordId = newPassword(userId, sessionId = sessionId)
            val claimId = newClaim(userId, "email", "abandoned@sweep.test", sessionId = sessionId)
            val linkId = newProviderLink("provider-sweep", userId, "subject-sweep", sessionId = sessionId)
            val enrollmentId = newTotpEnrollment(userId, sessionId = sessionId)
            val passkeyId = newPasskey(userId, sessionId = sessionId)
            repository<InteractiveFlowSessionRepository>().deleteById(sessionId)

            manager.deleteAbandoned()

            assertNull(repository<UserRepository>().findById(userId))
            assertNull(repository<PasswordRepository>().findById(passwordId))
            assertNull(repository<CollectedClaimRepository>().findById(claimId))
            assertNull(repository<ProviderUserInfoRepository>().findById(linkId))
            assertNull(repository<TotpEnrollmentRepository>().findById(enrollmentId))
            assertNull(repository<PasskeyRepository>().findById(passkeyId))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteAbandoned - Delete no row of an account promoted since the select`(database: Database) =
        withFixture(database) {
            val manager = database.bean<ProvisionalAccountManager>()
            val sessionId = newSession().id!!
            val userId = newUser(sessionId = sessionId)
            val passwordId = newPassword(userId, sessionId = sessionId)
            val claimId = newClaim(userId, "email", "promoted@sweep.test", sessionId = sessionId)
            val linkId = newProviderLink("provider-sweep-promoted", userId, "subject-sweep", sessionId = sessionId)
            val enrollmentId = newTotpEnrollment(userId, sessionId = sessionId)
            val passkeyId = newPasskey(userId, sessionId = sessionId)
            repository<InteractiveFlowSessionRepository>().deleteById(sessionId)

            holding(*promotionOf(userId)) {
                coroutineScope {
                    val sweep = async(Dispatchers.IO) { manager.deleteAbandoned() }
                    holdOpen()

                    assertFalse(sweep.isCompleted, "The sweep did not wait for the promotion holding the account.")

                    commit()
                    sweep.await()
                }
            }

            assertEquals(userId, repository<UserRepository>().findById(userId)?.id)
            assertEquals(passwordId, repository<PasswordRepository>().findById(passwordId)?.id)
            assertEquals(claimId, repository<CollectedClaimRepository>().findById(claimId)?.id)
            assertEquals(linkId, repository<ProviderUserInfoRepository>().findById(linkId)?.id)
            assertEquals(enrollmentId, repository<TotpEnrollmentRepository>().findById(enrollmentId)?.id)
            assertEquals(passkeyId, repository<PasskeyRepository>().findById(passkeyId)?.id)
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
}
