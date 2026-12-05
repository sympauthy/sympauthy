package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect

/**
 * Owns what a single [step] of an interactive flow session needs: whether it still needs its page, what it adds
 * after itself, and the writes it makes on completion.
 *
 * There is one implementation per [InteractiveFlowStep]; the one responsible for a step is resolved via
 * [InteractiveFlowHandlerRegistry]. A session may carry several steps, sequenced by [InteractiveFlowEngine].
 *
 * A handler only ever reads the session and describes what its step needs, and the engine acts on the
 * answers below; why it may only answer is `docs/design/interactive-flow.md`.
 */
interface InteractiveFlowStepHandler {

    /**
     * The step this handler is responsible for.
     */
    val step: InteractiveFlowStep

    /**
     * The page this step still needs the end-user to go through on the ongoing [session], or null once it is
     * settled (the step is resolved).
     *
     * A pure query: the page is abstract, and mapping it to a concrete redirect (web) or another transport
     * happens at the API boundary.
     */
    suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStepPage?

    /**
     * The follow-up steps that must run once this step is resolved (e.g. a sign-in requiring the second factor
     * of the account it settled before anything after it runs), evaluated against the ongoing [session].
     *
     * The engine inserts any of these not already present right after this step, in the order returned.
     * Returning steps already on the session is harmless; the default is none.
     */
    suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> = emptyList()

    /**
     * Decide this step's own terminal effect on the ongoing [session] — the writes it makes on completion (e.g. a
     * password reset applying the password chosen) — and return the writes it comes to.
     *
     * Asked once every step has resolved, for each step in order, outside any transaction: this is where
     * the effect does whatever I/O deciding it takes, and it writes nothing. The engine applies every
     * [PreparedTerminalEffect.Apply] inside the completion transaction, after the promotion, in the same order and
     * before the flow's own. [PreparedTerminalEffect.Fail] fails the session instead, before that transaction
     * opens. The default is [PreparedTerminalEffect.None], for a step with no terminal effect.
     */
    suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect =
        PreparedTerminalEffect.None

    /**
     * What this step has to say about where [session] stands, for an operator reading the session on the
     * admin API. Each entry is a code and the value behind it, in the order the operator reads them; the
     * interface rendering them owns the label.
     *
     * It takes the base [InteractiveFlowSession], unlike every other member, and **must answer for a session
     * in any shape** — no user, no attached record, a terminal status — emitting the code with no value rather
     * than throwing: nothing catches around the call. Why it is required, takes the base type and is not
     * caught is `docs/design/interactive-flow.md`.
     *
     * **It emits what an operator can act on, and never a credential.** A TOTP seed, a recovery code and an
     * authorization code are never among the entries; a value that exists so that only the client and the
     * browser hold it is a [DebugInformation.Presence] rather than published.
     *
     * **A code it emits is a contract.** Renaming or removing one breaks the interface keyed by it, and a code
     * it adds is listed beside the others where the admin API describes them.
     */
    suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation>
}
