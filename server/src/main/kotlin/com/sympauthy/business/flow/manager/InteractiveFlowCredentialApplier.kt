package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.securitycontext.model.ObservedRequest

/**
 * What a credential the end-user verified does to an interactive flow session under one [purpose], and which
 * provider that purpose lets the session be sent to.
 *
 * It sits beside the purpose's [InteractiveFlowPurposeHandler] and is resolved by purpose through
 * [InteractiveFlowPurposeRegistry], as the handler is, but it is not the handler: the handler only reads the
 * session, and this writes. [InteractiveFlowCredentialDispatcher] picks which purpose applies a credential; why
 * the two are apart is `docs/design/interactive-flow.md`.
 */
interface InteractiveFlowCredentialApplier {

    /**
     * The purpose this component applies credentials under.
     */
    val purpose: InteractiveFlowPurpose

    /**
     * Throw a recoverable business exception unless this purpose lets [session] be sent to authorize with the
     * provider [providerId] names.
     */
    suspend fun checkProviderMayAuthorize(session: OnGoingInteractiveFlowSession, providerId: String)

    /**
     * Apply [credential], verified on a request [observedRequest] names, to [session], and return the session as
     * it now stands — or null where this purpose applies no credential of that kind, which leaves the session as
     * it is.
     *
     * The request records the attempt around the verification and this together. [declareKind] is handed the
     * kind of attempt applying it is, where that is not the one the request opened it with, and null where it
     * authenticates nobody.
     */
    suspend fun apply(
        session: OnGoingInteractiveFlowSession,
        credential: VerifiedCredential,
        observedRequest: ObservedRequest,
        declareKind: (String?) -> Unit
    ): InteractiveFlowSession?
}
