package com.sympauthy.platform.telemetry

import io.micronaut.core.async.propagation.KotlinCoroutinePropagation
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The context a coroutine started by a bridge to a reactive type is handed: the trace of the code that started it,
 * which what the coroutine queries is traced and what it logs is stamped under. A propagated context with nothing in
 * it where there is none.
 *
 * The trace alone, and not the rest of the propagated context, for the reason
 * `docs/standards/general-code-standard.md` gives.
 *
 * Never no propagated context at all: a coroutine carrying none reads the one its thread was left with, and a thread
 * of the default dispatcher can be left with the connection of a transaction another coroutine has since closed.
 */
fun traceCoroutineContext(): CoroutineContext {
    val trace = PropagatedContext.getOrEmpty()
        .find(OpenTelemetryPropagationContext::class.java)
        .orElse(null)
    val propagated = trace?.let { PropagatedContext.empty().plus(it) } ?: PropagatedContext.empty()
    return KotlinCoroutinePropagation.addPropagatedContext(EmptyCoroutineContext, propagated)
}
