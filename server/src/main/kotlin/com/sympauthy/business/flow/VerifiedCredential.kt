package com.sympauthy.business.flow

import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.user.User
import java.time.LocalDateTime
import java.util.UUID

/**
 * A credential the end-user of an interactive flow session presented, once verified, and what it verified.
 *
 * Verifying binds nothing on the session, creates no account and refreshes none: what a credential does to the
 * session is the current step's, as `docs/design/interactive-flow.md` describes.
 */
sealed interface VerifiedCredential {

    /**
     * A password that matched one of [user]'s, the one [passwordId] identifies.
     */
    data class Password(
        val user: User,
        val passwordId: UUID
    ) : VerifiedCredential

    /**
     * A passkey of [user]'s, [passkey], that signed the challenge with user verification: it proves the account and
     * its second factor at once.
     */
    data class Passkey(
        val user: User,
        val passkey: com.sympauthy.business.mfa.Passkey
    ) : VerifiedCredential

    /**
     * The identity [provider] vouched for on its callback: the subject and the claims it asserts, in [claims],
     * and [linkedUserInfo], the committed link of that subject to an account, or null where it is linked to none.
     * [authenticationDate] is when the person authenticated at the provider, null where it states none this server
     * can trust.
     */
    data class ProviderIdentity(
        val provider: EnabledProvider,
        val claims: RawProviderClaims,
        val linkedUserInfo: ProviderUserInfo?,
        val authenticationDate: LocalDateTime? = null
    ) : VerifiedCredential
}
