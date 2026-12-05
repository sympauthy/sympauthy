package com.sympauthy.business.flow.model

/**
 * Where an ongoing [InteractiveFlowSession] stands: the [step] currently driving it — the first, in order, that
 * still needs its page — and the [page] that step presents.
 *
 * Read once per request, before its work, and handed to whatever in that request branches on the current step, so
 * every branch decides from one reading of the session — `docs/design/interactive-flow.md`.
 */
data class InteractiveFlowCurrentStep(
    val step: InteractiveFlowStep,
    val page: InteractiveFlowStepPage
)
