package com.sympauthy.business.flow.model

/**
 * What going back over a step settled in a session comes to, as its handler prepared it by
 * [com.sympauthy.business.flow.manager.InteractiveFlowStepHandler.prepareUndo], or what going back from a step's own
 * page withdraws, by [com.sympauthy.business.flow.manager.InteractiveFlowStepHandler.prepareWithdrawal].
 *
 * The handler reads the session to decide; the writes are the [Apply]'s, run by
 * [com.sympauthy.business.flow.manager.InteractiveFlowBackManager] only for the one step a back undoes.
 */
sealed interface PreparedUndo {

    /**
     * The end-user did something on this step in this session, and [apply] undoes it: it writes the session, and the
     * step's own record where it keeps one, and answers the session as it now stands.
     *
     * Run inside the transaction going back, so the undo and everything it takes out with it commit together.
     */
    fun interface Apply : PreparedUndo {
        suspend fun apply(session: OnGoingInteractiveFlowSession): OnGoingInteractiveFlowSession
    }

    /**
     * The end-user did nothing on this step in this session — it presented no page, or another step's action is what
     * settled it — so going back passes over it to the step before.
     */
    data object Pass : PreparedUndo

    /**
     * The end-user's action on this step changed the account rather than the session, so going back is not offered
     * across it.
     */
    data object Stop : PreparedUndo
}
