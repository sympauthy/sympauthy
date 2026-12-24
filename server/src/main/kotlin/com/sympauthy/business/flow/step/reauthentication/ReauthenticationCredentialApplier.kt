package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowCredentialApplier
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSignInRecorder
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.securitycontext.ObservedRequest
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowCredentialApplier] for the [InteractiveFlowStep.REAUTHENTICATION] gate: a credential the
 * end-user verified must be one of the account the gate names — **prove, never establish another**.
 *
 * Proving it records the proof, which signs that account in where the session has no user yet. A credential of
 * any other account is refused, and nothing is established. Either way it is a sign-in attempt, since it proves a
 * credential.
 */
@Singleton
class ReauthenticationCredentialApplier(
    @Inject private val reauthenticationManager: ReauthenticationInteractiveFlowStepManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val signInRecorder: InteractiveFlowSignInRecorder
) : InteractiveFlowCredentialApplier {

    override val steps = setOf(InteractiveFlowStep.REAUTHENTICATION)

    /**
     * Only a provider already linked to the account the gate names may be used, so only the account's own
     * providers prove it: any other is refused as [ProviderClaimsManager.checkLinkedTo] refuses it.
     */
    override suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String) {
        val userId = reauthenticationManager.fetchReauthenticationOrNull(session)?.userId
        providerClaimsManager.checkLinkedTo(userId, providerId)
    }

    /**
     * Record that [credential] proved the account the gate of [session] names, and return the session as it now
     * stands.
     *
     * A password or a passkey of another account is refused with the recoverable
     * `flow.reauthentication.wrong_account`, and a
     * provider identity linked to no account or to another with the recoverable `provider.not_linked`, so the
     * end-user retries on the same sign-in step. A provider
     * identity proving it has its stored claims refreshed, and a passkey proving it passes the session's second factor
     * too.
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

            is VerifiedCredential.Passkey -> {
                if (reauthentication == null || credential.user.id != reauthentication.userId) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "flow.reauthentication.wrong_account",
                        descriptionId = "description.flow.reauthentication.wrong_account"
                    )
                }
                reauthenticationManager.markAccountProven(
                    session = session,
                    reauthentication = reauthentication,
                    passwordId = null,
                    observedRequest = observedRequest,
                    passkeyId = credential.passkey.id
                )
            }

            is VerifiedCredential.ProviderIdentity -> {
                val linkedUserInfo = credential.linkedUserInfo
                if (reauthentication == null || linkedUserInfo?.userId != reauthentication.userId) {
                    // Somebody proved an identity that is not the account's: a failed sign-in against it.
                    reauthentication?.let {
                        signInRecorder.recordFailedSignIn(session, it.userId, AuditFailure.OTHER)
                    }
                    throw recoverableBusinessExceptionOf(
                        detailsId = "provider.not_linked",
                        descriptionId = "description.provider.not_linked",
                        "providerId" to credential.provider.id
                    )
                }
                providerClaimsManager.refreshUserInfo(linkedUserInfo, credential.claims)
                // After the check above: until then the round-trip proves an account, not the one this gate names.
                reauthenticationManager.markAccountProven(
                    session,
                    reauthentication,
                    passwordId = null,
                    observedRequest = observedRequest,
                    authenticationDate = credential.authenticationDate
                )
            }
        }
    }
}
