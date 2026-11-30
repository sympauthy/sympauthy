package com.sympauthy.business.flow.provider.manager

import com.sympauthy.business.flow.manager.InteractiveFlowPurposeHandler
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.provider.model.EnabledProvider
import com.sympauthy.business.provider.model.RawProviderClaims
import java.util.UUID

/**
 * Establishes the end-user of an interactive flow from a third-party provider round-trip whose subject is not yet
 * linked to any account: signs them up, or puts in front of the flow what must be cleared before anybody is.
 *
 * Creating a user — enforcing sign-up rules, honoring `auth.user-merging-enabled` and the configured identifier
 * claims, and consuming any invitation — is the OAuth2-authorize consumer's concern. The generic
 * [InteractiveFlowSessionOAuth2ProviderManager] owns the provider protocol (authorize, callback, token exchange,
 * claim resolution) and delegates this establish outcome here, so it stays free of consumer-specific identity
 * logic. This is the same inversion as [InteractiveFlowPurposeHandler]: the generic layer owns the abstraction,
 * the consumer (`business.flow.auth.manager`) implements it.
 */
interface ProviderUserEstablisher {

    /**
     * Establish the end-user of the [session] from the [rawUserInfo] just resolved from [provider], whose
     * subject is not yet linked to any account.
     */
    suspend fun establishNewProviderUser(
        session: OnGoingInteractiveFlowSession,
        provider: EnabledProvider,
        rawUserInfo: RawProviderClaims
    ): ProviderUserEstablishment
}

/**
 * Outcome of [ProviderUserEstablisher.establishNewProviderUser].
 */
sealed class ProviderUserEstablishment {

    /**
     * A new account, [userId], was created for the provider identity: the end-user signed up.
     */
    data class Established(val userId: UUID) : ProviderUserEstablishment()

    /**
     * Nobody was established: [session] now carries the gates the end-user must clear first, such as proving the
     * existing account the provider identity collided with.
     */
    data class Gated(val session: OnGoingInteractiveFlowSession) : ProviderUserEstablishment()
}
