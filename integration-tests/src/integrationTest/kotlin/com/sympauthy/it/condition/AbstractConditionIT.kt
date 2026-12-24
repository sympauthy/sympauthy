package com.sympauthy.it.condition

import com.nimbusds.jose.util.JSONObjectUtils
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.await
import com.sympauthy.it.httpGet
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertEquals
import java.time.Duration

/**
 * Shared support for the condition scenarios: a circuit breaker opening and closing within a scenario, and
 * `/health` read as the indicators it publishes.
 */
abstract class AbstractConditionIT : AbstractSympauthyIT() {

    // --- Configuration fixtures ---------------------------------------------------------------------

    /**
     * The breaker [breaker] names opening after [FAILURE_THRESHOLD] failures in a row and refusing calls for
     * [OPEN_DURATION], short enough for a scenario to wait out.
     */
    protected fun circuitBreakerConfig(breaker: String): Map<String, Any> = mapOf(
        "advanced" to mapOf(
            "circuit-breakers" to mapOf(
                breaker to mapOf(
                    "failure-threshold" to FAILURE_THRESHOLD,
                    "open-duration" to "${OPEN_DURATION.toSeconds()}s",
                ),
            ),
        ),
    )

    // --- /health ------------------------------------------------------------------------------------

    /** What `/health` answered: its HTTP status, its aggregate status and each indicator by name. */
    protected data class Health(val httpStatus: Int, val status: String, val indicators: Map<String, Indicator>) {

        /** The indicator published under [name], failing where `/health` publishes none. */
        fun indicator(name: String): Indicator =
            checkNotNull(indicators[name]) { "/health publishes no '$name' indicator: ${indicators.keys}" }
    }

    /** One indicator `/health` published: its status, and its details. */
    protected data class Indicator(val status: String, val details: Map<String, Any?>) {
        val impact: Any? get() = details["impact"]
    }

    /** What `/health` answers now. */
    protected fun health(sympauthy: SympauthyContainer): Health {
        val response = httpGet("${sympauthy.baseUrl}/health")
        val body = JSONObjectUtils.parse(response.body())
        val indicators = (body["details"] as? Map<*, *>).orEmpty().entries.associate { (name, indicator) ->
            indicator as Map<*, *>
            @Suppress("UNCHECKED_CAST")
            name as String to Indicator(
                status = indicator["status"] as String,
                details = (indicator["details"] as? Map<String, Any?>).orEmpty(),
            )
        }
        return Health(response.statusCode(), body["status"] as String, indicators)
    }

    /** What `/health` answers once [accepted] holds of it: a condition recovers over a quiet period. */
    protected fun awaitHealth(sympauthy: SympauthyContainer, accepted: (Health) -> Boolean): Health {
        var health: Health? = null
        await {
            health = health(sympauthy)
            accepted(health!!)
        }
        return health!!
    }

    /** Asserts that [indicator] reports [status], answered with a `200` as every status but `DOWN` is. */
    protected fun assertIndicator(health: Health, indicator: String, status: String, impact: String) {
        assertEquals(200, health.httpStatus, "/health answers 200 whatever a dependency does: $health")
        assertEquals(status, health.indicator(indicator).status, "the status of '$indicator': $health")
        assertEquals(impact, health.indicator(indicator).impact, "the impact of '$indicator': $health")
    }

    protected companion object {
        const val FAILURE_THRESHOLD = 2

        /**
         * Long enough for a scenario to assert what an open breaker does before its test call is let through.
         */
        val OPEN_DURATION: Duration = Duration.ofSeconds(10)
    }
}
