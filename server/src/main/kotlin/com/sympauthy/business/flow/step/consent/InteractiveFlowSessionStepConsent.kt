package com.sympauthy.business.flow.step.consent

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import java.time.LocalDateTime
import java.util.*

/**
 * What the end-user accepted on the consent page of an [InteractiveFlowStep.CONSENT] step, attached to an
 * [InteractiveFlowSession] once they accept, and taken back when they go back over the step.
 *
 * Keyed by [sessionId] and fetched via [ConsentInteractiveFlowStepManager], never carried on the session itself. It is
 * recorded in the end-user's consent only once the session completes, so an authorization that never completes
 * leaves nothing of it behind.
 */
data class InteractiveFlowSessionStepConsent(
    /**
     * Identifier of the [InteractiveFlowSession] this record is attached to.
     */
    val sessionId: UUID,

    /**
     * The scopes the consent page asked about when the end-user accepted them, every one of which they consented to.
     */
    val scopes: List<String>,

    /**
     * When the end-user accepted them.
     */
    val acceptedAt: LocalDateTime,
)
