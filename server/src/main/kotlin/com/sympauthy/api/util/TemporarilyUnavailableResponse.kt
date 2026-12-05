package com.sympauthy.api.util

import io.micronaut.http.HttpHeaders.RETRY_AFTER
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse

/**
 * Declares on every operation of the controller it marks the `503` an operation answers while this server does not
 * call the database, with its `Retry-After`: a controller whose operations can reach the database carries it.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@ApiResponse(
    responseCode = "503",
    description = TEMPORARILY_UNAVAILABLE_RESPONSE_DESCRIPTION,
    headers = [
        Header(name = RETRY_AFTER, description = RETRY_AFTER_HEADER_DESCRIPTION, schema = Schema(type = "integer"))
    ]
)
annotation class TemporarilyUnavailableResponse
