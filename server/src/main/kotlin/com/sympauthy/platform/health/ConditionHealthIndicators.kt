package com.sympauthy.platform.health

import com.sympauthy.platform.telemetry.traceCoroutineContext
import io.micronaut.health.HealthStatus
import io.micronaut.health.HealthStatus.UP
import io.micronaut.management.health.indicator.HealthIndicator
import io.micronaut.management.health.indicator.HealthResult
import jakarta.inject.Singleton
import kotlinx.coroutines.rx3.rxMaybe
import org.reactivestreams.Publisher

/**
 * Publishes one kind of dependency [ConditionMonitor] watches, under [name]: whether it is degraded, since when, and
 * what its outage does to serving, under `impact`, never with the failure itself. Why a degraded dependency leaves
 * `/health` and readiness answering `200`, and what liveness answers, is `docs/design/logging.md`.
 *
 * An indicator is published once its kind is [isAlwaysDeclared], or once a [ConditionDeclarer] names a condition of
 * its kind, or once one has degraded, and it reports [UP] until one fails, whether or not it has been called.
 */
abstract class ConditionHealthIndicator(
    private val conditionMonitor: ConditionMonitor,
    private val declarers: List<ConditionDeclarer>,
    private val name: String,
    private val impact: Impact
) : HealthIndicator {

    /**
     * Whether [condition] is of the kind this indicator publishes.
     */
    internal abstract fun publishes(condition: Condition): Boolean

    /**
     * Whether this indicator is published whatever the configuration declares.
     */
    protected open val isAlwaysDeclared: Boolean get() = false

    /**
     * The details of the [degraded] conditions of this indicator's kind, each under its own name where the kind holds
     * many, with `degraded-since` where it holds one.
     */
    protected abstract fun detailsOf(degraded: List<DegradedCondition>): Map<String, Any>

    /**
     * The status the [degraded] conditions of this indicator's kind give it, none of them being [UP].
     */
    protected open fun statusOf(degraded: List<DegradedCondition>): HealthStatus = DEGRADED

    override fun getResult(): Publisher<HealthResult> = rxMaybe(traceCoroutineContext()) {
        val degraded = conditionMonitor.listDegraded().filter { publishes(it.condition) }
        if (degraded.isEmpty() && !isDeclared()) return@rxMaybe null
        val details = sortedMapOf<String, Any>()
        details.putAll(detailsOf(degraded))
        // Written last, so that a dependency whose id is the key's own does not replace it.
        details[IMPACT] = impact.value
        HealthResult.builder(name)
            .status(if (degraded.isEmpty()) UP else statusOf(degraded))
            .details(details)
            .build()
    }.toFlowable()

    /**
     * Whether this indicator's kind is declared, asked of the declarers once: what the configuration declares is
     * fixed for the process.
     */
    @Volatile
    private var declared: Boolean? = null

    private suspend fun isDeclared(): Boolean = declared
        ?: (isAlwaysDeclared || declarers.any { declarer -> declarer.listDeclared().any(::publishes) })
            .also { declared = it }

    /**
     * What an outage of a dependency does to serving, fixed by the server rather than by the deployment.
     */
    enum class Impact(val value: String) {
        /**
         * Requests are served as before.
         */
        NONE("none"),

        /**
         * The feature using the dependency fails: a sign-in through a provider, a client's authorization, a mail, an
         * image.
         */
        FEATURE("feature"),

        /**
         * Requests are cut.
         */
        REQUESTS("requests")
    }

    companion object {
        /**
         * The key an indicator publishes its [Impact] under, beside the dependencies it lists by name.
         */
        const val IMPACT = "impact"
        private const val DEGRADED_SINCE = "degraded-since"

        /**
         * Partially operational: neither operational nor not, which the health endpoint answers with a `200`,
         * and ranked above `UNKNOWN` so that it is what an aggregate of the two reports.
         */
        val DEGRADED = HealthStatus("DEGRADED", "A dependency is degraded.", null, 500)

        /**
         * The database is not called, and the requests needing it are cut. It is answered with a `200` unless a
         * deployment maps it otherwise, and ranked above [DEGRADED] and below `DOWN`, so that `/health` reports it
         * whenever the database cuts requests and `DOWN` whenever the configuration is invalid.
         */
        val UNAVAILABLE = HealthStatus(
            "UNAVAILABLE", "The database is not called, and the requests needing it are cut.", null, 750
        )

        /**
         * The details of a kind holding one dependency: when it degraded, if it is degraded.
         */
        internal fun singleDetailsOf(degraded: List<DegradedCondition>): Map<String, Any> =
            degraded.firstOrNull()?.let { mapOf(DEGRADED_SINCE to it.since.toString()) } ?: emptyMap()

        /**
         * The details of a kind holding many dependencies: each degraded one under its name, with when it degraded.
         */
        internal fun namedDetailsOf(degraded: List<DegradedCondition>): Map<String, Any> =
            degraded.associateTo(sortedMapOf()) { (condition, since) ->
                condition.name to mapOf(DEGRADED_SINCE to since.toString())
            }
    }
}

@Singleton
class DatabaseHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "database", Impact.REQUESTS) {
    override val isAlwaysDeclared get() = true
    internal override fun publishes(condition: Condition) = condition is Condition.Database
    override fun detailsOf(degraded: List<DegradedCondition>) = singleDetailsOf(degraded)

    /**
     * [UNAVAILABLE] while the database's breaker refuses calls, the test call's included.
     */
    override fun statusOf(degraded: List<DegradedCondition>) =
        if (degraded.any(DegradedCondition::isOpen)) UNAVAILABLE else DEGRADED
}

@Singleton
class ConsoleHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "console", Impact.NONE) {
    override val isAlwaysDeclared get() = true
    internal override fun publishes(condition: Condition) = condition is Condition.Console
    override fun detailsOf(degraded: List<DegradedCondition>) = singleDetailsOf(degraded)
}

@Singleton
class MailHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "mail", Impact.FEATURE) {
    internal override fun publishes(condition: Condition) = condition is Condition.Mail
    override fun detailsOf(degraded: List<DegradedCondition>) = singleDetailsOf(degraded)
}

@Singleton
class CollectorHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "collector", Impact.NONE) {
    internal override fun publishes(condition: Condition) = condition is Condition.Collector
    override fun detailsOf(degraded: List<DegradedCondition>) = singleDetailsOf(degraded)
}

/**
 * Every provider, each degraded one listed by its id: a provider and a receiver may share one, which is why each kind
 * is an indicator of its own.
 */
@Singleton
class ProvidersHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "providers", Impact.FEATURE) {
    internal override fun publishes(condition: Condition) = condition is Condition.Provider
    override fun detailsOf(degraded: List<DegradedCondition>) = namedDetailsOf(degraded)
}

/**
 * Every receiver, each degraded one listed once by its id, whichever clients reference it.
 */
@Singleton
class ReceiversHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "receivers", Impact.FEATURE) {
    internal override fun publishes(condition: Condition) = condition is Condition.Receiver
    override fun detailsOf(degraded: List<DegradedCondition>) = namedDetailsOf(degraded)
}

/**
 * Every image fetched from a host, each degraded one listed by the name it is configured under.
 */
@Singleton
class BrandImagesHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "brand-images", Impact.FEATURE) {
    internal override fun publishes(condition: Condition) = condition is Condition.BrandImage
    override fun detailsOf(degraded: List<DegradedCondition>) = namedDetailsOf(degraded)
}

/**
 * The certificate the server answers HTTPS with, read again on a period.
 */
@Singleton
class CertificateHealthIndicator(
    conditionMonitor: ConditionMonitor,
    declarers: List<ConditionDeclarer>
) : ConditionHealthIndicator(conditionMonitor, declarers, "certificate", Impact.NONE) {
    internal override fun publishes(condition: Condition) = condition is Condition.Certificate
    override fun detailsOf(degraded: List<DegradedCondition>) = singleDetailsOf(degraded)
}
