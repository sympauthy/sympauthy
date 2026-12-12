package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import java.time.LocalDateTime
import java.util.*

/**
 * The progress of an [InteractiveFlowStep.REAUTHENTICATION] gate: which account the end-user must prove they
 * control, and how far they have gone in proving it, attached to an [InteractiveFlowSession].
 *
 * Keyed by [sessionId] and fetched via
 * [com.sympauthy.business.flow.step.reauthentication.ReauthenticationInteractiveFlowStepManager], never
 * carried on the session itself. The account is named here rather than read from [InteractiveFlowSession.userId],
 * because a gate put in front of a sign-in runs while the session has no user yet, and must not have one until the
 * account is proven. The MFA second factor runs as a separate step inserted after it,
 * [InteractiveFlowStep.MFA_CHALLENGE].
 */
data class InteractiveFlowSessionStepReauthentication(
    /**
     * Identifier of the [InteractiveFlowSession] this re-authentication progress is attached to.
     */
    val sessionId: UUID,

    /**
     * Identifier of the account the end-user must prove they control. Set when the gate is put on the session and
     * never changed: a credential proving any other account is refused.
     */
    val userId: UUID,

    /**
     * When the end-user proved the account's primary credential (a password or an already-linked provider), or
     * null while it is still pending. Acts as the resolved marker for the
     * [InteractiveFlowStep.REAUTHENTICATION] step (the required MFA second factor, when the account is
     * enrolled, is handled by a separate appended [InteractiveFlowStep.MFA_CHALLENGE]).
     */
    val primaryCredentialProvenDate: LocalDateTime? = null,

    /**
     * Identifier of the passkey that proved the account, or null where another credential proved it or none has yet.
     * A passkey proves the account's second factor too.
     */
    val passkeyId: UUID? = null,
) {
    /**
     * Whether the end-user has proven the account's primary credential.
     */
    val primaryCredentialProven: Boolean get() = primaryCredentialProvenDate != null
}
