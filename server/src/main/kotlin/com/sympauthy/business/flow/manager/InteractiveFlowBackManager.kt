package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedBack
import com.sympauthy.business.flow.model.PreparedUndo
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Takes an end-user of an interactive flow session back to the page before the one they are on, undoing on the
 * session what they did there.
 *
 * A back names the step whose page it was issued on, and is honoured only while the session stands on that step, or
 * on one that step's page is served beside. From there it asks the steps the session settled before it, last first,
 * what going back over each comes to, and undoes the first the end-user acted on. Nothing records the steps they went
 * through: why the step a back leads to is worked out from the session rather than from a history is
 * `docs/design/interactive-flow.md`.
 */
@Singleton
open class InteractiveFlowBackManager(
    @Inject private val handlerRegistry: InteractiveFlowHandlerRegistry,
    @Inject private val sessionManager: InteractiveFlowSessionManager
) {

    /**
     * What a back from the page of [from] comes to on [session], standing where [current] says:
     * [PreparedBack.None] where the session does not stand on [from] nor on a step its page is served beside, [from]
     * is the first step the end-user acted on in the session, or going back would cross a change to the account.
     *
     * A back from the page of a step the session has not reached, served beside the one it stands on, is
     * [PreparedBack.Stay]: it leads back to that step.
     */
    suspend fun prepareBack(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        from: InteractiveFlowStep
    ): PreparedBack {
        val currentStep = current?.step ?: return PreparedBack.None
        if (from == currentStep) {
            return prepareBackFrom(session, from)
        }
        if (currentStep !in handlerRegistry.getForStep(from).pageServedBeside) {
            return PreparedBack.None
        }
        val fromIndex = session.steps.indexOf(from)
        return if (fromIndex >= 0 && fromIndex < session.steps.indexOf(currentStep)) {
            prepareBackFrom(session, from)
        } else {
            PreparedBack.Stay
        }
    }

    /**
     * Take the end-user of [session], standing where [current] says, back from the page of [from], and return the
     * session as it now stands. Where the back undoes nothing, as [prepareBack] answers, the session is returned as it
     * is, to be redirected where it stands.
     */
    suspend fun goBack(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        from: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        return when (val back = prepareBack(session, current, from)) {
            PreparedBack.None, PreparedBack.Stay -> session
            is PreparedBack.Undo -> applyBack(session, back.undo)
        }
    }

    /**
     * Apply [undo] to [session], having first unset the step the end-user went back to before: going back further
     * leaves it, and the undo records the one it reopens where it reopens one.
     *
     * One transaction, so that the account a back discards, the steps it takes out and the session's own columns
     * commit together or not at all. The first write is version-guarded, so a back racing another write on the
     * session is a concurrent modification like any other, even where the undo writes only a step's record.
     */
    @Transactional
    internal open suspend fun applyBack(
        session: OnGoingInteractiveFlowSession,
        undo: PreparedUndo.Apply
    ): OnGoingInteractiveFlowSession {
        return undo.apply(sessionManager.setReopenedStep(session, null))
    }

    /**
     * Walk back from [from] on [session]: what [from] withdraws where it is a gate the end-user's own action added,
     * and otherwise the undo of the last step before it the end-user acted on, or [PreparedBack.None] where going back
     * stops first.
     */
    private suspend fun prepareBackFrom(
        session: OnGoingInteractiveFlowSession,
        from: InteractiveFlowStep
    ): PreparedBack {
        handlerRegistry.getForStep(from).prepareWithdrawal(session)?.let { return PreparedBack.Undo(it) }
        val fromIndex = session.steps.indexOf(from)
        if (fromIndex <= 0) return PreparedBack.None
        for (step in session.steps.subList(0, fromIndex).asReversed()) {
            when (val undo = handlerRegistry.getForStep(step).prepareUndo(session)) {
                is PreparedUndo.Apply -> return PreparedBack.Undo(undo)
                PreparedUndo.Pass -> continue
                PreparedUndo.Stop -> return PreparedBack.None
            }
        }
        return PreparedBack.None
    }
}
