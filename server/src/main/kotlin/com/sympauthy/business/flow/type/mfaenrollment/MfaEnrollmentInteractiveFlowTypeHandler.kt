package com.sympauthy.business.flow.type.mfaenrollment

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.InteractiveFlowTypeHandler
import jakarta.inject.Singleton

/**
 * [InteractiveFlowTypeHandler] for [InteractiveFlowType.MFA_ENROLLMENT], the enrollment a client or an administrator
 * started for a user.
 *
 * Completing it does nothing beyond what its steps did — the enrollment is the account's once its step confirms
 * it — and it returns the end-user to a page the client declared, as many times as they reach the completed
 * session.
 */
@Singleton
class MfaEnrollmentInteractiveFlowTypeHandler : InteractiveFlowTypeHandler {

    override val flowType = InteractiveFlowType.MFA_ENROLLMENT

    /**
     * Nothing: what an operator reads of an enrollment is its steps'.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
