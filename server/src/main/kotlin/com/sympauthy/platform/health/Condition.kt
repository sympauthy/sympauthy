package com.sympauthy.platform.health

import com.sympauthy.config.advanced.CircuitBreakerConfig
import com.sympauthy.config.advanced.CircuitBreakersConfig
import com.sympauthy.platform.pluralize
import io.r2dbc.spi.R2dbcNonTransientResourceException
import io.r2dbc.spi.R2dbcPermissionDeniedException
import io.r2dbc.spi.R2dbcTimeoutException
import io.r2dbc.spi.R2dbcTransientResourceException

/**
 * A dependency the server cannot fully work without, reported operational or degraded by [ConditionMonitor], and
 * open where its circuit breaker stopped calling it.
 *
 * Its subclasses are the conditions that exist, and each is published on `/health` by its [name] alone.
 * `docs/design/logging.md` says what makes a dependency one, and what a name may say.
 */
sealed class Condition {

    /**
     * The name the condition is published under, unique among the conditions of its kind.
     */
    abstract val name: String

    /**
     * The value the condition is recorded under on a metric's `condition`: its [name], prefixed with its kind
     * where `/health` publishes that kind under a key of its own, since a provider and a receiver may share an id.
     */
    open val metricName: String get() = name

    /**
     * What a line about the condition opens with.
     */
    internal abstract val subject: String

    /**
     * The sentence the ERROR opens with, saying what stopped working.
     */
    internal open val failingMessage: String get() = "$subject is failing"

    /**
     * [count] failures, worded as what failed, and what they [lost]: each count keyed by the singular noun
     * of what it counts.
     */
    internal open fun describeFailures(count: Long, lost: Map<String, Long>): String =
        "absorbed ${pluralize(count, "failure")}"

    /**
     * Whether [failure], caught wherever it surfaced, is this dependency failing rather than the operation
     * that met it. Only a condition that answers this can be handed a failure by [ConditionMonitor.absorb].
     */
    internal open fun isFailedBy(failure: Throwable): Boolean = false

    /**
     * The values of this dependency's circuit breaker among [circuitBreakers], or null where it has none: no request
     * waits on it. See `docs/standards/general-code-standard.md`.
     */
    internal open fun circuitBreakerOf(circuitBreakers: CircuitBreakersConfig): CircuitBreakerConfig? = null

    data object Database : Condition() {
        override val name = "database"
        override val subject = "The database"

        override fun circuitBreakerOf(circuitBreakers: CircuitBreakersConfig) = circuitBreakers.database

        /**
         * The database could not be reached, did not answer in time, refused this server's credentials, or
         * lost the connection a query was running on. A query that failed on a working connection is not.
         */
        override fun isFailedBy(failure: Throwable): Boolean = generateSequence(failure) { it.cause }.any {
            it is R2dbcNonTransientResourceException || it is R2dbcTransientResourceException ||
                it is R2dbcTimeoutException || it is R2dbcPermissionDeniedException
        }
    }

    data object Mail : Condition() {
        override val name = "mail"
        override val subject = "The mail sender"
    }

    /**
     * The queue every line below ERROR goes through on its way to the console. Its failures are the lines
     * it dropped.
     */
    data object Console : Condition() {
        override val name = "console"
        override val subject = "The console's queue"
        override val failingMessage = "The console's queue is full and dropping lines below ERROR"

        override fun describeFailures(count: Long, lost: Map<String, Long>): String =
            "dropped ${pluralize(count, "line")}"
    }

    /**
     * The collector traces, metrics and log records are exported to. Its failures are the exports it did not
     * accept, and what they lost is the spans and log records in them, never a metric: see
     * `docs/design/telemetry.md`.
     */
    data object Collector : Condition() {
        override val name = "collector"
        override val subject = "The telemetry collector"

        /**
         * The key a failed export counts the spans it lost under.
         */
        const val SPAN = "span"

        /**
         * The key a failed export counts the log records it lost under.
         */
        const val LOG_RECORD = "log record"

        override fun describeFailures(count: Long, lost: Map<String, Long>): String {
            val failed = "failed ${pluralize(count, "export")}"
            val losses = listOf(SPAN, LOG_RECORD).mapNotNull { noun -> lost[noun]?.let { pluralize(it, noun) } }
            return if (losses.isEmpty()) failed else "$failed and lost ${losses.joinToString(" and ")}"
        }
    }

    data class Provider(val providerId: String) : Condition() {
        override val name get() = providerId
        override val subject get() = "Provider '$providerId'"
        override val metricName get() = "provider:$providerId"

        override fun circuitBreakerOf(circuitBreakers: CircuitBreakersConfig) = circuitBreakers.providers
    }

    /**
     * A server of the deployment's receiving callbacks, one dependency whichever client or callback a call to it
     * was made for.
     */
    data class Receiver(val receiverId: String) : Condition() {
        override val name get() = receiverId
        override val subject get() = "Receiver '$receiverId'"
        override val metricName get() = "receiver:$receiverId"

        override fun circuitBreakerOf(circuitBreakers: CircuitBreakersConfig) = circuitBreakers.receivers
    }

    /**
     * The host the image a deployment configured under [imageName] is fetched from.
     */
    data class BrandImage(val imageName: String) : Condition() {
        override val name get() = imageName
        override val subject get() = "The host of image '$imageName'"
    }

    /**
     * The certificate files the server reads again on a period. Its failures are the reloads that failed a check,
     * each of which left the certificate read before in service.
     */
    data object Certificate : Condition() {
        override val name = "certificate"
        override val subject = "The certificate"
        override val failingMessage =
            "The certificate files failed their checks on a reload, and the certificate read before them is still " +
                "served"

        override fun describeFailures(count: Long, lost: Map<String, Long>): String =
            "failed ${pluralize(count, "reload")}"
    }
}
