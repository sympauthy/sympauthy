package com.sympauthy.business.flow.reauth.manager

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowCredentialApplier
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowCredentialApplier] for the [InteractiveFlowPurpose.REAUTHENTICATION] gate: a credential the
 * end-user verified must be one of the account the gate names — **prove, never establish another**.
 *
 * Proving it records the proof, which signs that account in where the session has no user yet. A credential of
 * any other account is refused, and nothing is established. Either way it is a sign-in attempt, since it proves a
 * credential.
 */
@Singleton
class ReauthenticationCredentialApplier(
    @Inject private val reauthenticationManager: InteractiveFlowSessionReauthenticationManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager
) : InteractiveFlowCredentialApplier {

    override val purpose = InteractiveFlowPurpose.REAUTHENTICATION

    /**
     * Only a provider already linked to the account the gate names may be used, so only the account's own
     * providers prove it: any other is refused with the recoverable `flow.reauthentication.provider_not_linked`.
     */
    override suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String) {
        val userId = reauthenticationManager.fetchReauthenticationOrNull(session)?.userId
        if (userId == null || providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, providerId) == null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.reauthentication.provider_not_linked",
                descriptionId = "description.flow.reauthentication.provider_not_linked"
            )
        }
    }

    /**
     * Record that [credential] proved the account the gate of [session] names, and return the session as it now
     * stands.
     *
     * A password of another account is refused with the recoverable `flow.reauthentication.wrong_account`, and a
     * provider identity linked to no account or to another with the recoverable
     * `flow.reauthentication.provider_not_linked`, so the end-user retries on the same sign-in step. A provider
     * identity proving it has its stored claims refreshed.
     */
    override suspend fun apply(
        session: OnGoingInteractiveFlowSession,
        credential: VerifiedCredential,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        return when (credential) {
            is VerifiedCredential.Password -> {
                if (reauthentication == null || credential.user.id != reauthentication.userId) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "flow.reauthentication.wrong_account",
                        descriptionId = "description.flow.reauthentication.wrong_account"
                    )
                }
                reauthenticationManager.markAccountProven(
                    session, reauthentication, credential.passwordId, observedRequest
                )
            }

            is VerifiedCredential.ProviderIdentity -> {
                val linkedUserInfo = credential.linkedUserInfo
                if (reauthentication == null || linkedUserInfo?.userId != reauthentication.userId) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "flow.reauthentication.provider_not_linked",
                        descriptionId = "description.flow.reauthentication.provider_not_linked"
                    )
                }
                providerClaimsManager.refreshUserInfo(linkedUserInfo, credential.claims)
                // After the check above: until then the round-trip proves an account, not the one this gate names.
                reauthenticationManager.markAccountProven(session, reauthentication, null, observedRequest)
            }
        }
    }
}
