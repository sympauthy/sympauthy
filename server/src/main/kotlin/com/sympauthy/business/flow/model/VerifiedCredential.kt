package com.sympauthy.business.flow.model

import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.business.provider.model.RawProviderClaims
import com.sympauthy.business.user.model.User
import java.util.UUID

/**
 * A credential the end-user of an interactive flow session presented, once verified, and what it verified.
 *
 * Verifying binds nothing on the session, creates no account and refreshes none: what a credential does to the
 * session is the current purpose's, as `docs/design/interactive-flow.md` describes.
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
     * The identity [provider] vouched for on its callback: the subject and the claims it asserts, in [claims],
     * and [linkedUserInfo], the committed link of that subject to an account, or null where it is linked to none.
     */
    data class ProviderIdentity(
        val provider: EnabledProvider,
        val claims: RawProviderClaims,
        val linkedUserInfo: ProviderUserInfo?
    ) : VerifiedCredential
}
