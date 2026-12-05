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
     * Start a call to [condition] for [operation], to be reported with [end] once it ends, or with [abandon] where what
     * made it was cancelled.
     *
     * Throws the [RefusedCallException] the condition's breaker refuses it with, having recorded the refusal.
     */
    fun begin(condition: Condition, operation: String): RemoteCall {
        val start = System.nanoTime()
        val admitted = try {
            conditionMonitor.admit(condition)
        } catch (refused: RefusedCallException) {
            record(condition, operation, System.nanoTime() - start) { put(OUTCOME, REJECTED) }
            throw refused
        }
        return RemoteCall(admitted, operation, start)
    }

    /**
     * Report that [call] ended with [outcome], with the [failure] that says how if it failed, and [lost] what it
     * counts.
     */
    fun end(
        call: RemoteCall,
        outcome: Outcome,
        failure: Throwable? = null,
        lost: Map<String, Long> = emptyMap()
    ) {
        when (outcome) {
            Outcome.Success, is Outcome.Refused -> conditionMonitor.reportCallAnswered(call.admitted)
            is Outcome.Error -> conditionMonitor.reportCallFailure(call.admitted, failure, lost = lost)
        }
        record(call.admitted.condition, call.operation, System.nanoTime() - call.start) { putOutcome(outcome) }
    }

    /**
     * Report that [call] ended neither answered nor failed, because what made it was cancelled. It is not timed.
     */
    fun abandon(call: RemoteCall) {
        conditionMonitor.abandonCall(call.admitted)
    }

    /**
     * Run [block] as a call made to [condition] for [operation], and report it once it ends: a success if
     * [block] returns, and what [judge] says of what it throws otherwise. What [block] throws is rethrown.
     *
     * Throws the [RefusedCallException] the condition's breaker refuses the call with, without running [block].
     */
    suspend fun <T> observe(
        condition: Condition,
        operation: String,
        judge: (Throwable) -> Outcome,
        block: suspend () -> T
    ): T {
        val call = begin(condition, operation)
        val result = try {
            block()
        } catch (cancelled: CancellationException) {
            // A caller still active was not cancelled: what it awaited timed out, which is the call failing.
            if (currentCoroutineContext().isActive) end(call, judge(cancelled), cancelled) else abandon(call)
            throw cancelled
        } catch (failure: Throwable) {
            end(call, judge(failure), failure)
            throw failure
        }
        end(call, Outcome.Success)
        return result
    }

    /**
     * Report a call made to [condition] for [operation], which ended with [outcome] after [elapsedNanos], with
     * the [failure] that says how if it failed, and [lost] what it counts.
     *
     * It is for a dependency without a circuit breaker alone, whose calls are never refused: one with a breaker is
     * called through [begin].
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
 * A call [RemoteCallMonitor.begin] let through, made for [operation] and started at [start], in nanoseconds.
 */
class RemoteCall internal constructor(
    internal val admitted: ConditionCall,
    internal val operation: String,
    internal val start: Long
)
