package com.sympauthy.business.flow.model

/**
 * Where one step of a session stands, and what its handler has to say about it.
 *
 * All three parts are derived rather than stored: [status] from the session's completed-step list and the
 * engine's read-only walk, and [debugInformation] from the handler that owns [step].
 */
data class InteractiveFlowStepProgress(
    val step: InteractiveFlowStep,
    val status: InteractiveFlowStepStatus,
    val debugInformation: List<DebugInformation>
)

/**
 * Where a step stands within the session carrying it.
 */
enum class InteractiveFlowStepStatus {
    /** The engine has recorded this step as resolved, and it is not the one the end-user is stopped at. */
    COMPLETED,

    /**
     * The first step still needing its page, which is the one the end-user is stopped at. A terminal session
     * has none; a session that was ongoing when it expired still does, and that is the whole question an
     * operator opens it with.
     */
    CURRENT,

    /** Neither resolved nor driving: a step the session has not reached. */
    PENDING
}
