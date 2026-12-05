package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect

/**
 * Owns what a single [flowType] does for whoever started a session running it: what completing does for them, and
 * whether the session hands the end-user back more than once.
 *
 * There is one implementation per [InteractiveFlowType]; the one responsible for a type is resolved via
 * [InteractiveFlowHandlerRegistry]. What the end-user goes through on the way is the session's steps', each
 * owned by an [InteractiveFlowStepHandler].
 *
 * Like a step handler, it only ever reads the session and answers, and the engine acts on the answers below; why
 * is `docs/design/interactive-flow.md`.
 */
interface InteractiveFlowTypeHandler {

    /**
     * The flow this handler is responsible for.
     */
    val flowType: InteractiveFlowType

    /**
     * Decide what completing the ongoing [session] does for whoever started it (e.g. an authorization granting the
     * scopes and issuing its code) and return the writes it comes to.
     *
     * Asked once every step has resolved, after every step's own effect has been prepared, outside any
     * transaction: this is where the effect does whatever I/O deciding it takes, and it writes nothing. The engine
     * applies a [PreparedTerminalEffect.Apply] inside the completion transaction after every step's writes.
     * [PreparedTerminalEffect.Fail] fails the session instead, before that transaction opens. The default is
     * [PreparedTerminalEffect.None], for a type whose completion does nothing beyond its steps' writes.
     */
    suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect =
        PreparedTerminalEffect.None

    /**
     * Whether a session running this type hands the end-user back only once, to the request that completed it.
     *
     * Where it does, a later request on the completed session — a reload, a second tab, the loser of a double
     * submit — is answered [InteractiveFlowStepPage.AlreadyCompleted] rather than handed back again. The default
     * is false, for a hand-off carrying nothing that may only be given out once.
     */
    val handsOffOnce: Boolean
        get() = false

    /**
     * What this type has to say about where [session] stands that none of its steps says, for an operator reading
     * the session on the admin API — such as what an authorization request asked for. Each entry is a code and the
     * value behind it, in the order the operator reads them; the interface rendering them owns the label. A flow
     * holding nothing of its own answers an empty list.
     *
     * It is held to every rule [InteractiveFlowStepHandler.debugInformation] is: it takes a session in any shape
     * and answers for it rather than throwing, it emits no credential, and a code it emits is a contract.
     */
    suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation>
}
