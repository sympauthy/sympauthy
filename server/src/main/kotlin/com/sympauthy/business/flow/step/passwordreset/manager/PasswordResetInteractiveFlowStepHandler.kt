package com.sympauthy.business.flow.step.passwordreset.manager

import com.sympauthy.business.flow.manager.InteractiveFlowStepHandler
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.PASSWORD_RESET] gate: the end-user, who followed the
 * sign-in page's link to reset a password they forgot, asks for a code on the reset page
 * ([InteractiveFlowStepPage.ResetPassword]).
 *
 * The step is put on the session, with the two after it, only once an identifier is submitted, which
 * [InteractiveAuthFlowSessionPasswordResetManager] records — so it is settled from the moment it is there, and the
 * page is otherwise served beside the sign-in it was reached from.
 */
@Singleton
class PasswordResetInteractiveFlowStepHandler(
    @Inject private val passwordResetManager: InteractiveFlowSessionPasswordResetManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.PASSWORD_RESET

    override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage? {
        return if (passwordResetManager.fetchPasswordResetOrNull(session) == null) {
            InteractiveFlowStepPage.ResetPassword
        } else {
            null
        }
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
