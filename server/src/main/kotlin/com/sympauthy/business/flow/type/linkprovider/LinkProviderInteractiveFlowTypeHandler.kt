package com.sympauthy.business.flow.type.linkprovider

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.InteractiveFlowTypeHandler
import jakarta.inject.Singleton

/**
 * [InteractiveFlowTypeHandler] for [InteractiveFlowType.LINK_PROVIDER], the link of a provider a client or an
 * administrator started for a user.
 *
 * Completing it does nothing beyond what its steps did — the link is written once the provider's callback
 * verifies the identity — and it returns the end-user to a page the client declared, as many times as they reach
 * the completed session.
 */
@Singleton
class LinkProviderInteractiveFlowTypeHandler : InteractiveFlowTypeHandler {

    override val flowType = InteractiveFlowType.LINK_PROVIDER

    /**
     * Nothing: what an operator reads of a link is its steps'.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> = emptyList()
}
