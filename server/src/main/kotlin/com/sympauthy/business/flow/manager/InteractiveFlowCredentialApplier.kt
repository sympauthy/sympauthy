package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.securitycontext.model.ObservedRequest

/**
 * What a credential the end-user verified does to an interactive flow session under the [purposes] it serves, and
 * which provider those purposes let the session be sent to.
 *
 * It sits beside the handlers of its purposes and is resolved by purpose through [InteractiveFlowPurposeRegistry],
 * as a handler is, but it is not a handler: a handler only reads the session, and this writes.
 * [InteractiveFlowCredentialDispatcher] picks which purpose applies a credential; why the two are apart is
 * `docs/design/interactive-flow.md`.
 */
interface InteractiveFlowCredentialApplier {

    /**
     * The purposes this component applies credentials under, each served by no other component: several where they
     * apply a credential alike and differ only in the step they present.
     */
    val purposes: Set<InteractiveFlowPurpose>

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
