package com.sympauthy.config.exception

import com.sympauthy.exception.LocalizedException
import io.micronaut.http.HttpStatus
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR

/**
 * A configuration found invalid at startup, met where something requires it. The errors that disabled it were
 * written once, by the verdict on the configuration, so it names none of them and is answered with a `500` and no
 * description. See `docs/standards/exception-code-standard.md`.
 */
class InvalidConfigException : LocalizedException(
    recoverable = false,
    detailsId = "config.invalid"
) {
    override val answeredStatus: HttpStatus get() = INTERNAL_SERVER_ERROR
}
