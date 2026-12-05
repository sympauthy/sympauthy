package com.sympauthy.api.exception

import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.RefusedCallException
import com.sympauthy.platform.monitoring.model.refusedCallOrNull
import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.micronaut.http.HttpStatus.SERVICE_UNAVAILABLE

/**
 * The refusal of a request that needed the database while its circuit breaker was open, answered `503` with the
 * error code RFC 6749 §4.1.2.1 gives a server temporarily unable to handle a request, and with a `Retry-After` saying
 * in how many seconds the breaker lets its next test call through.
 *
 * It is recoverable: the same request sent again once that time has passed may be served.
 */
class TemporarilyUnavailableException(
    refusal: RefusedCallException
) : LocalizedHttpException(
    status = SERVICE_UNAVAILABLE,
    recoverable = true,
    detailsId = TEMPORARILY_UNAVAILABLE,
    descriptionId = "description.$TEMPORARILY_UNAVAILABLE",
    throwable = refusal
) {

    private val retryAfterSeconds = refusal.retryAfterSeconds

    override val headers: Map<String, String> get() = mapOf(RETRY_AFTER to retryAfterSeconds.toString())

    companion object {
        /**
         * The code, spelled as RFC 6749 spells it on every surface, as `internal_server_error` is a status's own code.
         */
        const val TEMPORARILY_UNAVAILABLE = "temporarily_unavailable"
    }
}

/**
 * The refusal of a call to the database that caused this failure, wherever it was wrapped on its way up, or null where
 * the database's breaker refused nothing. A call to another dependency its own breaker refused is not one: what meets
 * it fails as it would have failed had that dependency failed.
 */
fun Throwable.databaseRefusalOrNull(): RefusedCallException? =
    refusedCallOrNull()?.takeIf { it.condition == Condition.Database }
