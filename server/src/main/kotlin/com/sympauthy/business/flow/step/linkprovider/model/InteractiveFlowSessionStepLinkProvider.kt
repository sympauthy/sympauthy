package com.sympauthy.business.flow.step.linkprovider.model

import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.provider.model.InteractiveFlowSessionProvider
import java.util.*

/**
 * The intent of an [InteractiveFlowStep.LINK_PROVIDER] step: which third-party identity provider is to
 * be linked to the session's [InteractiveFlowSession.userId], fixed by the time the step runs, attached to an
 * [InteractiveFlowSession].
 *
 * Keyed by [sessionId] and fetched via
 * [com.sympauthy.business.flow.step.linkprovider.manager.LinkProviderInteractiveFlowStepManager], never carried
 * on the session itself. It holds only the *intent* (the target provider, set at session start); the transient
 * provider-authorization state (provider id + OIDC nonce) lives in [InteractiveFlowSessionProvider], and the
 * durable link, once created, in the provider user-info store.
 */
data class InteractiveFlowSessionStepLinkProvider(
    /**
     * Identifier of the [InteractiveFlowSession] this link intent is attached to.
     */
    val sessionId: UUID,

    /**
     * Identifier of the third-party identity provider to link to the session's user.
     */
    val providerId: String,

    /**
     * The subject, at [providerId], of the only identity this step may link, or null where it links whichever
     * identity the provider answers with.
     *
     * Set where the end-user signed in with that identity before the link was asked for — a sign-in colliding
     * with an existing account — so that the identity they approved attaching is the one linked. A link a client
     * or an administrator started names none.
     */
    val subject: String? = null,
)
