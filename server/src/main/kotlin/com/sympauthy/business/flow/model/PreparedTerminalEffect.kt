package com.sympauthy.business.flow.model

import com.sympauthy.business.exception.BusinessException

/**
 * A purpose's or a flow's terminal effect as its handler prepared it, by
 * [com.sympauthy.business.flow.manager.InteractiveFlowPurposeHandler.prepareTerminalEffect] or
 * [com.sympauthy.business.flow.manager.InteractiveFlowTypeHandler.prepareTerminalEffect], once every purpose of a
 * session has resolved.
 *
 * The effect is the handler's own concern-specific work (e.g. a password reset applying the password chosen, an
 * authorization granting scopes and recording consent); marking a purpose complete and completing the session is
 * the engine's job, not the handler's.
 */
sealed interface PreparedTerminalEffect {

    /**
     * The terminal effect is decided, and [apply] writes it.
     *
     * The engine runs [apply] inside the completion transaction, after the promotion and the completion write,
     * so it does no I/O beyond the database: the promotion's locks are held until that transaction commits. A mail
     * it queues is one of those writes, and leaves only once the transaction has committed.
     */
    fun interface Apply : PreparedTerminalEffect {
        suspend fun apply()
    }

    /**
     * The purpose or the flow has no terminal effect, and the session completes without one.
     */
    data object None : PreparedTerminalEffect

    /**
     * The terminal effect cannot let the flow complete; the engine fails the session with [error] without
     * opening the completion transaction.
     */
    data class Fail(val error: BusinessException) : PreparedTerminalEffect
}
