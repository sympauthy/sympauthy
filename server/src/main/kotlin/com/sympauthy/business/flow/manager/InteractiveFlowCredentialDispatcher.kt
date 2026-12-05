package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.flow.model.acceptsAnyUser
import com.sympauthy.business.flow.model.establishingStepOrNull
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Picks the step whose [InteractiveFlowCredentialApplier] applies a credential the end-user verified, and
 * answers which provider a session may be sent to the same way.
 *
 * It reads the request's [InteractiveFlowCurrentStep] and the session, never the engine, in this order:
 * 1. where [InteractiveFlowStep.REAUTHENTICATION] is current, it proves the account it names;
 * 2. wherever the session may still take any account, the step it carries to establish one —
 *    [InteractiveFlowStep.SIGN_IN] or [InteractiveFlowStep.SIGN_UP] — establishes it, whatever step is
 *    current;
 * 3. where [InteractiveFlowStep.LINK_PROVIDER] is current and the session's account is fixed, it links a
 *    provider's identity to it;
 * 4. anywhere else, no step applies anything.
 */
@Singleton
class InteractiveFlowCredentialDispatcher(
    @Inject private val handlerRegistry: InteractiveFlowHandlerRegistry,
    @Inject private val providerClaimsManager: ProviderClaimsManager
) {

    /**
     * Apply [credential] to [session] through the step [current] and the session pick, and return the session
     * as it now stands, as [InteractiveFlowCredentialApplier.apply] describes.
     *
     * Where no step applies it, the session is returned unchanged, to be redirected where it stands, and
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
     * Where no step answers, only a provider already linked to the session's account may be used, so it proves
     * that account, and a session holding no account is refused, as [ProviderClaimsManager.checkLinkedTo] refuses.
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
        providerClaimsManager.checkLinkedTo(session.userId, providerId)
    }

    private fun pickOrNull(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?
    ): InteractiveFlowCredentialApplier? {
        val step = when {
            current?.step == InteractiveFlowStep.REAUTHENTICATION -> InteractiveFlowStep.REAUTHENTICATION
            session.acceptsAnyUser -> session.establishingStepOrNull ?: return null
            current?.step == InteractiveFlowStep.LINK_PROVIDER && session.userId != null ->
                InteractiveFlowStep.LINK_PROVIDER

            else -> return null
        }
        return handlerRegistry.getCredentialApplierForStep(step)
    }
}
