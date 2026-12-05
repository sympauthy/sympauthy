package com.sympauthy.business.flow.model

/**
 * Where an ongoing [InteractiveFlowSession] stands: the [purpose] currently driving it — the first, in order,
 * that still needs a step — and the [step] that purpose presents.
 *
 * Read once per request, before its work, and handed to whatever in that request branches on the current purpose,
 * so every branch decides from one reading of the session — `docs/design/interactive-flow.md`.
 */
data class InteractiveFlowCurrentStep(
    val purpose: InteractiveFlowPurpose,
    val step: InteractiveFlowStep
)
