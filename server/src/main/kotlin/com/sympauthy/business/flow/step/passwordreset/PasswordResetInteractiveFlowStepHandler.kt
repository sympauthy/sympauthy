package com.sympauthy.business.flow.step.passwordreset

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.acceptsAnyUser
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.PASSWORD_RESET] gate: the end-user, who followed the
 * sign-in page's link to reset a password they forgot, asks for a code on the reset page
 * ([InteractiveFlowStepPage.ResetPassword]).
 *
 * The step is put on the session, with the two after it, only once an identifier is submitted, which
 * [PasswordResetInteractiveFlowStepManager] records — so it is settled from the moment it is there, and the
 * page is otherwise served beside the sign-in it was reached from.
 */
@Singleton
class PasswordResetInteractiveFlowStepHandler(
    @Inject private val passwordResetManager: PasswordResetInteractiveFlowStepManager,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.PASSWORD_RESET

    override val pageServedBeside = setOf(InteractiveFlowStep.PASSWORD_RESET_VALIDATION)

    /**
     * The reset page until an identifier is submitted, and again while the end-user, having gone back to it, has not
     * submitted one again and the session may still take any account.
     *
     * A session given an account another way meanwhile — a sign-in through the link the reset's pages offer, a code
     * typed on a stale page — leaves the reset behind: its page would only send the end-user back to itself.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        return if (
            passwordResetManager.fetchPasswordResetOrNull(session) == null ||
            (session.reopenedStep == step && session.acceptsAnyUser)
        ) {
            InteractiveFlowStepPage.ResetPassword
        } else {
            null
        }
    }

    /**
     * The reset waits for an identifier again, keeping the one typed until another is. [PreparedUndo.Pass] where the
     * session no longer takes any account: the reset was left for another way in, and the end-user acted on it no
     * more.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        if (!session.acceptsAnyUser) return PreparedUndo.Pass
        return PreparedUndo.Apply { sessionManager.setReopenedStep(it, step) }
    }

    /**
     * The reset is withdrawn, as [PasswordResetInteractiveFlowStepManager.withdrawReset] does, and the end-user is
     * back on the step it stood in front of. Null while the session carries no reset: there is nothing to undo, and
     * the way back to the sign-in is the link its page offers.
     */
    override suspend fun prepareWithdrawal(session: OnGoingInteractiveFlowSession): PreparedUndo.Apply? {
        if (step !in session.steps) return null
        return PreparedUndo.Apply(passwordResetManager::withdrawReset)
    }

    /**
     * The account a code went to and when it was asked for. Not the identifier typed, which may be somebody else's
     * address.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val passwordReset = passwordResetManager.fetchPasswordResetOrNull(session)
        return listOf(
            DebugInformation.Text("code_sent_to_user_id", passwordReset?.userId?.toString()),
            DebugInformation.Date("requested_at", passwordReset?.requestedDate)
        )
    }
}
