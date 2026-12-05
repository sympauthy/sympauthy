package com.sympauthy.business.flow.step.passwordreset.mapper

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.password.model.HashedPassword
import com.sympauthy.data.model.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionStepPasswordResetEntity] to the
 * [InteractiveFlowSessionStepPasswordReset] business model.
 *
 * The new password is read only once its choice is dated: the hash and the salt are empty until then, as
 * the entity says. A row whose date and hash disagree is refused rather than read as one or the other.
 */
@Singleton
class InteractiveFlowSessionStepPasswordResetMapper {

    fun toInteractiveFlowSessionStepPasswordReset(
        entity: InteractiveFlowSessionStepPasswordResetEntity
    ): InteractiveFlowSessionStepPasswordReset {
        return InteractiveFlowSessionStepPasswordReset(
            sessionId = entity.sessionId,
            login = entity.login,
            userId = entity.userId,
            requestedDate = entity.requestedDate,
            codeProvenDate = entity.codeProvenDate,
            newPassword = newPassword(entity),
            passwordChosenDate = entity.passwordChosenDate
        )
    }

    /**
     * The new password [entity] holds, or null where none is chosen yet, refusing the row where the hash is
     * empty once a password is chosen or present while none is.
     */
    private fun newPassword(entity: InteractiveFlowSessionStepPasswordResetEntity): HashedPassword? {
        val chosen = entity.passwordChosenDate != null
        if (chosen == entity.hashedPassword.isEmpty()) {
            throw internalBusinessExceptionOf(
                detailsId = "mapper.interactive_flow_session_step_password_reset.invalid_property",
                values = arrayOf("property" to "hashedPassword")
            )
        }
        if (chosen == entity.salt.isEmpty()) {
            throw internalBusinessExceptionOf(
                detailsId = "mapper.interactive_flow_session_step_password_reset.invalid_property",
                values = arrayOf("property" to "salt")
            )
        }
        return if (chosen) HashedPassword(salt = entity.salt, hash = entity.hashedPassword) else null
    }
}
