package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Picks the purpose whose [InteractiveFlowCredentialApplier] applies a credential the end-user verified, and
 * answers which provider a session may be sent to the same way.
 *
 * It reads the request's [InteractiveFlowCurrentStep] and the session, never the engine, in this order:
 * 1. where [InteractiveFlowPurpose.REAUTHENTICATION] is current, it proves the account it names;
 * 2. wherever the session may still take any account, [InteractiveFlowPurpose.OAUTH2_AUTHORIZE] establishes one,
 *    whatever purpose is current;
 * 3. where [InteractiveFlowPurpose.LINK_PROVIDER] is current and the session's account is fixed, it links a
 *    provider's identity to it;
 * 4. anywhere else, no purpose applies anything.
 */
@Singleton
class InteractiveFlowCredentialDispatcher(
    @Inject private val purposeRegistry: InteractiveFlowPurposeRegistry,
    @Inject private val providerClaimsManager: ProviderClaimsManager
) {

    /**
     * Apply [credential] to [session] through the purpose [current] and the session pick, and return the session
     * as it now stands, as [InteractiveFlowCredentialApplier.apply] describes.
     *
     * Where no purpose applies it, the session is returned unchanged, to be redirected where it stands, and
     * [declareKind] is handed null: a credential proving who the poster is says nothing about who this flow
     * belongs to, so it is no attempt.
     */
    suspend fun apply(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        credential: VerifiedCredential,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession {
        return pickOrNull(session, current)?.apply(session, credential, observedRequest, declareKind)
            ?: session.also { declareKind(null) }
    }

    /**
     * Throw a recoverable business exception unless [session], standing where [current] says, may be sent to
     * authorize with the provider [providerId] names.
     *
     * Where no purpose answers, only a provider already linked to the session's account may be used, so it proves
     * that account, and a session holding no account is refused with `flow.reauthentication.provider_not_linked`.
     */
    suspend fun checkProviderMayAuthorize(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        providerId: String
    ) {
        val applier = pickOrNull(session, current)
        if (applier != null) {
            return applier.checkProviderMayAuthorize(session, providerId)
        }
        val userId = session.userId
        if (userId == null || providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, providerId) == null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.reauthentication.provider_not_linked",
                descriptionId = "description.flow.reauthentication.provider_not_linked"
            )
        }
    }

    private fun pickOrNull(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?
    ): InteractiveFlowCredentialApplier? {
        val purpose = when {
            current?.purpose == InteractiveFlowPurpose.REAUTHENTICATION -> InteractiveFlowPurpose.REAUTHENTICATION
            session.acceptsAnyUser -> InteractiveFlowPurpose.OAUTH2_AUTHORIZE
            current?.purpose == InteractiveFlowPurpose.LINK_PROVIDER && session.userId != null ->
                InteractiveFlowPurpose.LINK_PROVIDER

            else -> return null
        }
        return purposeRegistry.getCredentialApplierForPurpose(purpose)
    }
}
