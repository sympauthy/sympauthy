package com.sympauthy.business.flow

/**
 * Where an ongoing [InteractiveFlowSession] stands: the [step] currently driving it — the first, in the order the
 * engine walks them, that still needs its page — the [page] that step presents, and the [session] as that walk left
 * it.
 *
 * The walk records on [session] alone the steps it marks complete and the follow-ups it inserts, so [step] is always
 * one of its steps, even a follow-up no request has persisted yet. Work deciding from [step] runs on [session], and a
 * write anchored to [step] then finds it there.
 *
 * Read once per request, before its work, and handed to whatever in that request branches on the current step, so
 * every branch decides from one reading of the session — `docs/design/interactive-flow.md`.
 */
data class InteractiveFlowCurrentStep(
    val step: InteractiveFlowStep,
    val page: InteractiveFlowStepPage,
    val session: OnGoingInteractiveFlowSession
)
