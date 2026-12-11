package com.sympauthy.platform.telemetry

import io.micronaut.core.async.propagation.KotlinCoroutinePropagation
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.http.context.ServerHttpRequestContext
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.trace.Span
import io.opentelemetry.instrumentation.api.instrumenter.LocalRootSpan

/**
 * The attribute [name] of the request the caller serves, or null where it serves none or the request carries
 * none: a scheduled job, the work at startup.
 *
 * It is read off the context the coroutine carries, as the trace is, so that what a change records of the request
 * it was made under need not be handed down through every call between the route and the change.
 */
suspend fun currentRequestAttributeOrNull(name: String): Any? =
    ServerHttpRequestContext.find<Any>(currentPropagatedContext()).orElse(null)
        ?.getAttribute(name)
        ?.orElse(null)

/**
 * The trace and the span of the request the caller serves, or null where it serves none or telemetry is off.
 *
 * Its span is the first one opened in this process for the request, whether it is sampled or not: an unsampled
 * span still has the ids its log lines carry.
 */
suspend fun currentRequestTraceOrNull(): SpanReference? {
    val trace = currentPropagatedContext().find(OpenTelemetryPropagationContext::class.java).orElse(null)
        ?: return null
    val span = LocalRootSpan.fromContextOrNull(trace.context) ?: Span.fromContext(trace.context)
    return span.spanContext.takeIf { it.isValid }?.let(SpanReference::of)
}

private suspend fun currentPropagatedContext(): PropagatedContext =
    KotlinCoroutinePropagation.findPropagatedContext() ?: PropagatedContext.getOrEmpty()
