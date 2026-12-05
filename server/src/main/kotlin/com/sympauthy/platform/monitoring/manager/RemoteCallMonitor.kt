package com.sympauthy.platform.monitoring.manager

import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.Outcome
import com.sympauthy.platform.monitoring.model.RefusedCallException
import com.sympauthy.platform.monitoring.telemetry.manager.OUTCOME
import com.sympauthy.platform.monitoring.telemetry.manager.nanosToSeconds
import com.sympauthy.platform.monitoring.telemetry.manager.putOutcome
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.common.AttributesBuilder
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * Every call this server makes outside its process: let through by the circuit breaker of the [Condition] the call
 * is made to, timed on `sympauthy.remote_call.duration`, and reported to that condition, whose state
 * [ConditionMonitor] holds. An [Outcome.Error] is a failure of the condition; a success and an [Outcome.Refused] are
 * both its answer, a refusal being one to what was sent.
 *
 * A call the breaker refused is recorded under the outcome [REJECTED], which this metric alone carries, and is no
 * failure of the condition.
 *
 * The collector's exports are not reported here: its condition recovers only once every signal has exported
 * again, which the exporters report to [ConditionMonitor] themselves.
 */
@Singleton
class RemoteCallMonitor(
    private val conditionMonitor: ConditionMonitor,
    openTelemetry: OpenTelemetry
) {

    private val callDuration = openTelemetry.getMeter(INSTRUMENTATION_SCOPE)
        .histogramBuilder(REMOTE_CALL_DURATION)
        .setDescription("Duration of the calls this server makes outside its process.")
        .setUnit("s")
        .setExplicitBucketBoundariesAdvice(CALL_BUCKETS)
        .build()

    /**
     * Run [block] as a call made to [condition] for [operation], and report it once it ends: what [judgeResult] says
     * of what [block] returns, which is a success unless told otherwise, and what [judge] says of what it throws.
     * What [block] throws is rethrown.
     *
     * A cancellation is no answer of the dependency's: where the caller is still active, what it awaited timed out,
     * which is the call failing, and otherwise the call is abandoned, neither answered nor failed.
     *
     * Throws the [RefusedCallException] the condition's breaker refuses the call with, without running [block].
     */
    suspend fun <T> observe(
        condition: Condition,
        operation: String,
        judge: (Throwable) -> Outcome,
        judgeResult: (T) -> Verdict = { Verdict.SUCCESS },
        block: suspend () -> T
    ): T = called(condition, operation, judge, judgeResult, { block() }) { call, cancelled ->
        if (currentCoroutineContext().isActive) end(call, Outcome.errorOf(cancelled), cancelled) else abandon(call)
    }

    /**
     * [observe] for a [block] that blocks its thread rather than suspend, which nothing cancels.
     */
    fun <T> observeBlocking(
        condition: Condition,
        operation: String,
        judge: (Throwable) -> Outcome,
        block: () -> T
    ): T = called(condition, operation, judge, { Verdict.SUCCESS }, block) { call, _ -> abandon(call) }

    /**
     * The one lifecycle of a call: let through by the breaker, then ended once whatever [block] does, a [Throwable]
     * included, so that a test call never holds the breaker refusing.
     */
    private inline fun <T> called(
        condition: Condition,
        operation: String,
        judge: (Throwable) -> Outcome,
        judgeResult: (T) -> Verdict,
        block: () -> T,
        cancelled: (RemoteCall, CancellationException) -> Unit
    ): T {
        val call = begin(condition, operation)
        val result = try {
            block()
        } catch (cancellation: CancellationException) {
            cancelled(call, cancellation)
            throw cancellation
        } catch (failure: Throwable) {
            end(call, judge(failure), failure)
            throw failure
        }
        val verdict = judgeResult(result)
        end(call, verdict.outcome, verdict.failure)
        return result
    }

    /**
     * Start a call to [condition] for [operation], having recorded and thrown the [RefusedCallException] its
     * breaker refuses it with.
     */
    private fun begin(condition: Condition, operation: String): RemoteCall {
        val start = System.nanoTime()
        val admitted = try {
            conditionMonitor.admit(condition)
        } catch (refused: RefusedCallException) {
            record(condition, operation, System.nanoTime() - start) { put(OUTCOME, REJECTED) }
            throw refused
        }
        return RemoteCall(admitted, operation, start)
    }

    private fun end(call: RemoteCall, outcome: Outcome, failure: Throwable? = null) {
        when (outcome) {
            Outcome.Success, is Outcome.Refused -> conditionMonitor.reportCallAnswered(call.admitted)
            is Outcome.Error -> conditionMonitor.reportCallFailure(call.admitted, failure)
        }
        record(call.admitted.condition, call.operation, System.nanoTime() - call.start) { putOutcome(outcome) }
    }

    private fun abandon(call: RemoteCall) {
        conditionMonitor.abandonCall(call.admitted)
    }

    /**
     * How a call that returned ended: with [outcome], and the [failure] that says how where the dependency answered
     * with one rather than throwing it.
     */
    data class Verdict(val outcome: Outcome, val failure: Throwable? = null) {
        companion object {
            val SUCCESS = Verdict(Outcome.Success)
        }
    }

    /**
     * Report a call made to [condition] for [operation], which ended with [outcome] after [elapsedNanos], with
     * the [failure] that says how if it failed, and [lost] what it counts.
     *
     * It is for a dependency without a circuit breaker alone, whose calls are never refused: one with a breaker is
     * called through [observe].
     */
    fun reportCall(
        condition: Condition,
        operation: String,
        elapsedNanos: Long,
        outcome: Outcome,
        failure: Throwable? = null,
        lost: Map<String, Long> = emptyMap()
    ) {
        when (outcome) {
            Outcome.Success, is Outcome.Refused -> conditionMonitor.reportSuccess(condition)
            is Outcome.Error -> conditionMonitor.reportFailures(condition, 1, failure, lost = lost)
        }
        record(condition, operation, elapsedNanos) { putOutcome(outcome) }
    }

    private fun record(
        condition: Condition,
        operation: String,
        elapsedNanos: Long,
        outcome: AttributesBuilder.() -> AttributesBuilder
    ) {
        callDuration.record(
            elapsedNanos.nanosToSeconds(),
            Attributes.builder()
                .put(CONDITION, condition.metricName)
                .put(OPERATION, operation)
                .outcome()
                .build()
        )
    }

    companion object {
        const val REMOTE_CALL_DURATION = "sympauthy.remote_call.duration"

        /**
         * The outcome of a call the condition's circuit breaker refused without making it.
         */
        const val REJECTED = "rejected"

        private const val INSTRUMENTATION_SCOPE = "com.sympauthy.remote_call"

        private val CONDITION = AttributeKey.stringKey("condition")
        private val OPERATION = AttributeKey.stringKey("operation")

        /**
         * From a call answered on the same network to a provider timing out.
         */
        private val CALL_BUCKETS = listOf(0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0)
    }
}

/**
 * A call the breaker let through, made for [operation] and started at [start], in nanoseconds.
 */
private class RemoteCall(
    val admitted: ConditionCall,
    val operation: String,
    val start: Long
)
