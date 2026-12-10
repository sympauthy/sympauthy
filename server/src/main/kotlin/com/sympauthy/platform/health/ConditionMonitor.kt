package com.sympauthy.platform.health

import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.CircuitBreakerConfig
import com.sympauthy.config.advanced.CircuitBreakersConfig
import com.sympauthy.config.advanced.circuitBreakersOrShipped
import com.sympauthy.platform.log.loggerForClass
import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.toKotlinDuration

/**
 * Whether each [Condition] is operational, degraded or open, as this instance observed it.
 *
 * **The first failure degrades a condition and writes the ERROR**, synchronously, on the thread that
 * reported it. A failure while it is degraded is only counted.
 *
 * **A condition with a circuit breaker opens once its threshold of failures has come in a row**, and [admit] refuses
 * every call to it until its open duration has passed. The first call after lets itself through as the one test
 * call: its failure opens the breaker again, and its success returns it to degraded. A test call left unreported
 * for an open duration is replaced by the next call. A condition without a breaker never opens. Only a call [admit]
 * let through moves the breaker, and only while the breaker is still where it was when it let the call through.
 *
 * **A condition recovers on a success followed by [QUIET_PERIOD] without a failure**, and says so in one
 * line at INFO, with how long it was degraded and what it absorbed. The quiet period runs out when
 * [endQuietPeriods] is next called after it.
 *
 * A success reported while a condition is operational costs a map lookup and nothing else: it is
 * reported on every call a dependency answers. The first one is what makes the condition observed, so that
 * [listObserved] names every dependency that has answered, degraded or not.
 *
 * `docs/design/logging.md` is the design this implements.
 */
@Singleton
class ConditionMonitor private constructor(
    circuitBreakers: () -> CircuitBreakersConfig
) {

    /**
     * A monitor whose breakers open on the values [uncheckedAdvancedConfig] holds, or on the shipped ones while it is
     * refused.
     */
    @Inject
    constructor(uncheckedAdvancedConfig: Provider<AdvancedConfig>) : this({
        uncheckedAdvancedConfig.get().circuitBreakersOrShipped
    })

    /**
     * A monitor whose breakers open on [circuitBreakers].
     */
    constructor(circuitBreakers: CircuitBreakersConfig = CircuitBreakersConfig.SHIPPED) : this({ circuitBreakers })

    private val logger = loggerForClass()

    /**
     * Read once the first call is admitted rather than when the monitor is built: the monitor is built with the first
     * connection factory, before the configuration needs to be.
     */
    private val circuitBreakers by lazy(circuitBreakers)

    private val states = ConcurrentHashMap<Condition, AtomicReference<State>>()

    /**
     * Every failure a condition was reported with and that something still holds, by identity: a [Throwable]
     * does not override `equals`. A failure nothing holds any more cannot reach [absorb], so it is let go.
     */
    private val reported: MutableSet<Throwable> = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap())
    )

    /**
     * Let a call to [condition] through, or throw a [RefusedCallException] where its breaker is open.
     *
     * The call is reported once it ends, with [reportCallFailure], [reportCallAnswered] or, where what made it was
     * cancelled before it ended either way, [abandonCall]. A test call holds every other call refused until it is
     * reported, or for an open duration at most: the next call then makes the test in its place, and the late report
     * of the one it replaced no longer moves the breaker.
     */
    fun admit(condition: Condition, now: Instant = Instant.now()): ConditionCall {
        val breaker = condition.circuitBreakerOf(circuitBreakers) ?: return ConditionCall(condition, null, false)
        val state = stateOf(condition)
        while (true) {
            val current = state.get()
            if (current !is Open) return ConditionCall(condition, current.generation, false)
            val testingSince = current.testingSince
            if (testingSince == null && now.isBefore(current.until)) {
                throw RefusedCallException(condition, Duration.between(now, current.until))
            }
            if (testingSince != null && now.isBefore(testingSince.plus(breaker.openDuration))) {
                throw RefusedCallException(condition, Duration.ZERO)
            }
            val next = current.copy(
                testingSince = now,
                generation = if (testingSince == null) current.generation else current.generation + 1
            )
            if (state.compareAndSet(current, next)) return ConditionCall(condition, next.generation, true)
        }
    }

    /**
     * Whether [admit] would refuse a call to [condition] at [now]: its breaker is open and its open duration has not
     * passed, or a test call is in flight. It moves nothing.
     */
    fun isRefusing(condition: Condition, now: Instant = Instant.now()): Boolean {
        val breaker = condition.circuitBreakerOf(circuitBreakers) ?: return false
        val current = states[condition]?.get() as? Open ?: return false
        val testingSince = current.testingSince
        return if (testingSince == null) {
            now.isBefore(current.until)
        } else {
            now.isBefore(testingSince.plus(breaker.openDuration))
        }
    }

    /**
     * Report that [call] failed with [failure], if there is one, which lost what [lost] counts.
     *
     * A call ended twice is reported the first time only.
     */
    fun reportCallFailure(
        call: ConditionCall,
        failure: Throwable? = null,
        now: Instant = Instant.now(),
        lost: Map<String, Long> = emptyMap()
    ) {
        if (!call.end()) return
        val breaker = call.condition.circuitBreakerOf(circuitBreakers)
        if (breaker == null || call.generation == null) {
            reportFailures(call.condition, 1, failure, now, lost)
            return
        }
        failure?.let(reported::add)
        val state = stateOf(call.condition)
        while (true) {
            val current = state.get()
            val isCurrent = current.generation == call.generation
            val next = when (current) {
                is Operational -> {
                    val run = if (isCurrent) 1 else 0
                    openedOrDegraded(breaker, now, Degraded(now, 1, lost, null, run, current.generation))
                }

                is Degraded -> {
                    val counted = current.counted(1, lost)
                    if (isCurrent) openedOrDegraded(breaker, now, counted.copy(run = current.run + 1)) else counted
                }

                is Open -> when {
                    isCurrent && call.isTest && current.isTesting -> current.reopened(breaker, now).counted(1, lost)
                    else -> current.counted(1, lost)
                }
            }
            if (state.compareAndSet(current, next)) {
                if (current is Operational) writeFailing(call.condition, failure)
                return
            }
        }
    }

    /**
     * Report that [call] was answered: with what it asked for, or with a refusal of what it sent.
     *
     * A call ended twice is reported the first time only.
     */
    fun reportCallAnswered(call: ConditionCall, now: Instant = Instant.now()) {
        if (!call.end()) return
        if (call.generation == null) {
            reportSuccess(call.condition, now)
            return
        }
        val state = stateOf(call.condition)
        while (true) {
            val current = state.get()
            if (current.generation != call.generation) return
            val next = when (current) {
                is Operational -> return
                is Degraded -> current.copy(run = 0, quietSince = current.quietSince ?: now)
                is Open -> if (call.isTest && current.isTesting) current.closed(now) else return
            }
            if (state.compareAndSet(current, next)) return
        }
    }

    /**
     * Report that [call] ended neither answered nor failed, because what made it was cancelled. Where it was the test
     * call, the next call makes the test instead.
     */
    fun abandonCall(call: ConditionCall) {
        if (!call.end() || !call.isTest) return
        val state = stateOf(call.condition)
        while (true) {
            val current = state.get()
            if (current !is Open || !current.isTesting || current.generation != call.generation) return
            if (state.compareAndSet(current, current.copy(testingSince = null))) return
        }
    }

    /**
     * Report that [condition] failed, with the [failure] that says how, if there is one, outside any call [admit] let
     * through: its breaker does not move.
     *
     * Only a failure saying the dependency is unwell is reported; one the caller provoked by what it sent
     * is not.
     */
    fun reportFailure(condition: Condition, failure: Throwable? = null, now: Instant = Instant.now()) {
        reportFailures(condition, 1, failure, now)
    }

    /**
     * Report that [condition] failed [count] times, the last of them with [failure] if there is one, and that
     * the failures lost what [lost] counts, under the keys [condition] declares. Its breaker does not move.
     */
    fun reportFailures(
        condition: Condition,
        count: Long,
        failure: Throwable? = null,
        now: Instant = Instant.now(),
        lost: Map<String, Long> = emptyMap()
    ) {
        failure?.let(reported::add)
        val state = stateOf(condition)
        while (true) {
            val current = state.get()
            val next = when (current) {
                is Operational -> Degraded(now, count, lost, null, 0, current.generation)
                is Degraded -> current.counted(count, lost)
                is Open -> current.counted(count, lost)
            }
            if (state.compareAndSet(current, next)) {
                if (current is Operational) writeFailing(condition, failure)
                return
            }
        }
    }

    /**
     * Report that [condition] answered, outside any call [admit] let through. While it is degraded, the first
     * success after a failure starts its quiet period.
     */
    fun reportSuccess(condition: Condition, now: Instant = Instant.now()) {
        val state = stateOf(condition)
        while (true) {
            val current = state.get()
            if (current !is Degraded || current.quietSince != null) return
            if (state.compareAndSet(current, current.copy(quietSince = now))) return
        }
    }

    /**
     * Report [failure] to the condition it says is failing, if it says one is, and answer whether it did or
     * whether a condition was already reported with it.
     *
     * A caller about to write [failure] to the log writes nothing when this answers true. A failure a condition
     * was reported with, or one it caused, answers true and is not counted again: a remote call's failure
     * reaches whoever surfaces it after [RemoteCallMonitor] has reported it. So does a call a breaker refused, which
     * is no failure at all. A condition already degraded is not reported to again.
     */
    fun absorb(failure: Throwable, now: Instant = Instant.now()): Boolean {
        if (failure.refusedCallOrNull() != null) return true
        if (generateSequence(failure) { it.cause }.any(reported::contains)) return true
        val condition = ABSORBING_CONDITIONS.firstOrNull { it.isFailedBy(failure) } ?: return false
        if (!isDegraded(condition)) {
            reportFailure(condition, failure, now)
        }
        return true
    }

    /**
     * Every condition this instance has observed, each with whether it is degraded now, an open one included.
     */
    fun listObserved(): Map<Condition, Boolean> = states.mapValues { (_, state) -> state.get().isDegraded }

    /**
     * Recover every condition whose quiet period started [QUIET_PERIOD] or more before [now] without a
     * failure since.
     */
    fun endQuietPeriods(now: Instant = Instant.now()) {
        states.forEach { (condition, state) ->
            val current = state.get()
            if (current !is Degraded) return@forEach
            val quietSince = current.quietSince ?: return@forEach
            if (Duration.between(quietSince, now) < QUIET_PERIOD) return@forEach
            if (state.compareAndSet(current, Operational(current.generation))) {
                val degradedFor = Duration.between(current.since, now).truncatedTo(ChronoUnit.SECONDS)
                logger.info {
                    "${condition.subject} recovered after ${degradedFor.toKotlinDuration()} degraded, having " +
                        "${condition.describeFailures(current.failures, current.lost)}."
                }
            }
        }
    }

    /**
     * Whether [condition] is degraded now, an open one included.
     */
    fun isDegraded(condition: Condition): Boolean = states[condition]?.get()?.isDegraded == true

    /**
     * The conditions degraded now, each with the moment it degraded and whether its breaker is open.
     */
    fun listDegraded(): List<DegradedCondition> = states.mapNotNull { (condition, state) ->
        when (val current = state.get()) {
            is Operational -> null
            is Degraded -> DegradedCondition(condition, current.since)
            is Open -> DegradedCondition(condition, current.since, isOpen = true)
        }
    }

    private fun stateOf(condition: Condition): AtomicReference<State> =
        states.computeIfAbsent(condition) { AtomicReference(Operational(0)) }

    private fun writeFailing(condition: Condition, failure: Throwable?) {
        logger.error(failure) {
            "${condition.failingMessage}: the server is not fully operational. Every failure " +
                "until it recovers is counted rather than written."
        }
    }

    /**
     * [degraded] opened for [CircuitBreakerConfig.openDuration] where its run has reached the threshold of
     * [breaker], and [degraded] itself otherwise.
     */
    private fun openedOrDegraded(breaker: CircuitBreakerConfig, now: Instant, degraded: Degraded): State =
        if (degraded.run < breaker.failureThreshold) {
            degraded
        } else {
            Open(
                since = degraded.since,
                failures = degraded.failures,
                lost = degraded.lost,
                until = now.plus(breaker.openDuration),
                testingSince = null,
                generation = degraded.generation + 1
            )
        }

    /**
     * Where a condition stands. Its [generation] changes each time its breaker opens, so that a call let through
     * before can tell it no longer moves the breaker.
     */
    private sealed interface State {
        val generation: Long
        val isDegraded: Boolean
    }

    private data class Operational(override val generation: Long) : State {
        override val isDegraded get() = false
    }

    /**
     * A condition degraded [since] that moment, having absorbed [failures] that lost what [lost] counts, quiet since
     * [quietSince] if it has answered since its last failure, and failed the last [run] calls in a row.
     */
    private data class Degraded(
        val since: Instant,
        val failures: Long,
        val lost: Map<String, Long>,
        val quietSince: Instant?,
        val run: Int,
        override val generation: Long
    ) : State {
        override val isDegraded get() = true

        fun counted(count: Long, other: Map<String, Long>) =
            copy(failures = failures + count, lost = lost.plusCounts(other), quietSince = null)
    }

    /**
     * A condition degraded [since] that moment whose breaker refuses every call until [until], and every call but
     * the test while one is in flight, made [testingSince] that moment.
     */
    private data class Open(
        val since: Instant,
        val failures: Long,
        val lost: Map<String, Long>,
        val until: Instant,
        val testingSince: Instant?,
        override val generation: Long
    ) : State {
        override val isDegraded get() = true

        val isTesting get() = testingSince != null

        fun counted(count: Long, other: Map<String, Long>) =
            copy(failures = failures + count, lost = lost.plusCounts(other))

        fun reopened(breaker: CircuitBreakerConfig, now: Instant) =
            copy(until = now.plus(breaker.openDuration), testingSince = null, generation = generation + 1)

        fun closed(now: Instant) = Degraded(since, failures, lost, quietSince = now, run = 0, generation)
    }

    companion object {
        /**
         * The conditions a failure caught anywhere can be recognised as.
         */
        private val ABSORBING_CONDITIONS: List<Condition> = listOf(Condition.Database)

        /**
         * How long a degraded condition has to go without a failure after a success to recover, which
         * also bounds the ERROR lines one condition writes to one per period.
         */
        val QUIET_PERIOD: Duration = Duration.ofSeconds(30)
    }
}

/**
 * These counts and [other]'s, summed key by key.
 */
private fun Map<String, Long>.plusCounts(other: Map<String, Long>): Map<String, Long> =
    if (other.isEmpty()) this else (keys + other.keys).associateWith { (this[it] ?: 0) + (other[it] ?: 0) }

/**
 * A call [ConditionMonitor.admit] let through to [condition], while its breaker stood at [generation], as its test
 * call where [isTest]. A condition without a breaker has no [generation].
 */
class ConditionCall internal constructor(
    val condition: Condition,
    internal val generation: Long?,
    internal val isTest: Boolean
) {
    private val ended = AtomicBoolean(false)

    /**
     * Mark the call ended, and answer whether this is the first time it is.
     */
    internal fun end(): Boolean = ended.compareAndSet(false, true)
}

/**
 * A [condition] degraded [since] that moment, whose breaker refuses calls where [isOpen].
 */
data class DegradedCondition(
    val condition: Condition,
    val since: Instant,
    val isOpen: Boolean = false
)
