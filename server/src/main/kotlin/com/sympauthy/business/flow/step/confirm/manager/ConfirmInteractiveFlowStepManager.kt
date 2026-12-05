package com.sympauthy.business.flow.step.confirm.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.mapper.InteractiveFlowSessionStepConfirmMapper
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.confirm.model.InteractiveFlowSessionStepConfirm
import com.sympauthy.data.model.flow.step.confirm.InteractiveFlowSessionStepConfirmEntity
import com.sympauthy.data.repository.flow.step.confirm.InteractiveFlowSessionStepConfirmRepository
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime

/**
 * Manager in charge of the confirm parameter attached to an [InteractiveFlowSession] by an
 * [com.sympauthy.business.flow.model.InteractiveFlowStep.CONFIRM] gate. It provides methods to:
 * - store (upsert) what the end-user is asked to approve and who initiated it.
 * - fetch the confirm record of a session.
 * - mark the confirmation as approved (the resolved marker of the CONFIRM step), and take the approval back.
 */
@Singleton
class ConfirmInteractiveFlowStepManager(
    @Inject private val confirmRepository: InteractiveFlowSessionStepConfirmRepository,
    @Inject private val confirmMapper: InteractiveFlowSessionStepConfirmMapper,
) {

    /**
     * Store what the end-user of [session] is asked to approve, upserting the session's confirm record with the
     * [action] and the [clientId] that initiated it (null for an administrator-initiated action). The record
     * starts unconfirmed.
     */
    suspend fun setConfirm(
        session: OnGoingInteractiveFlowSession,
        action: ConfirmActionType,
        clientId: String? = null
    ): InteractiveFlowSessionStepConfirm {
        val entity = InteractiveFlowSessionStepConfirmEntity(
            sessionId = session.id,
            action = action.name,
            clientId = clientId,
            confirmedDate = null
        )
        if (confirmRepository.findBySessionId(session.id) != null) {
            confirmRepository.update(entity)
        } else {
            confirmRepository.save(entity)
        }
        return confirmMapper.toInteractiveFlowSessionStepConfirm(entity)
    }

    /**
     * Return the [InteractiveFlowSessionStepConfirm] record attached to the [session], or null if the session
     * carries no confirm gate.
     */
    suspend fun fetchConfirmOrNull(session: InteractiveFlowSession): InteractiveFlowSessionStepConfirm? {
        return confirmRepository.findBySessionId(session.id)
            ?.let(confirmMapper::toInteractiveFlowSessionStepConfirm)
    }

    /**
     * Mark the confirmation of [session] as approved by the end-user, resolving the CONFIRM step.
     *
     * Throws an unrecoverable [com.sympauthy.business.exception.BusinessException] if the session carries no
     * confirm record (the CONFIRM step was never set up).
     */
    suspend fun markConfirmed(session: OnGoingInteractiveFlowSession): InteractiveFlowSessionStepConfirm {
        val entity = confirmRepository.findBySessionId(session.id)
            ?: throw internalBusinessExceptionOf("flow.confirm.missing_record")
        val confirmed = entity.copy(confirmedDate = LocalDateTime.now())
        confirmRepository.update(confirmed)
        return confirmMapper.toInteractiveFlowSessionStepConfirm(confirmed)
    }

    /**
     * Take back the approval the end-user gave on [session], so the CONFIRM step asks for it again. Writes nothing
     * where the session carries no confirm record.
     */
    suspend fun markUnconfirmed(session: OnGoingInteractiveFlowSession) {
        val entity = confirmRepository.findBySessionId(session.id) ?: return
        confirmRepository.update(entity.copy(confirmedDate = null))
    }
}
