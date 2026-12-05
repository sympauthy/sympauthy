package com.sympauthy.business.flow.model

/**
 * What a back from a step's page comes to on a session, as
 * [com.sympauthy.business.flow.manager.InteractiveFlowBackManager.prepareBack] answers it.
 */
sealed interface PreparedBack {

    /**
     * No back is offered: the session does not stand where the page was served for, the step is the first the
     * end-user acted on, or going back would cross a change to the account.
     */
    data object None : PreparedBack

    /**
     * The back leads to the step the session stands on, undoing nothing: the page was served beside that step, for a
     * step the session has not reached.
     */
    data object Stay : PreparedBack

    /**
     * The back leads to the step before, and [undo] undoes on the session what the end-user did there.
     */
    data class Undo(val undo: PreparedUndo.Apply) : PreparedBack
}
