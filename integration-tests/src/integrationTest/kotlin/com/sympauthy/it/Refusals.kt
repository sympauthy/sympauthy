package com.sympauthy.it

import com.nimbusds.jose.util.JSONObjectUtils
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import java.net.http.HttpResponse

/**
 * Asserts [response] refused with HTTP [status] and that its `error` is exactly [error], the RFC 6749 value a
 * client branches on, reporting [message] when it did not.
 */
fun assertOAuthError(
    response: HttpResponse<String>,
    status: Int,
    error: String,
    message: String,
) = assertRefusal(response.statusCode(), response.body(), "error", status, error, message)

/**
 * [assertOAuthError] for a refusal the generated client threw. Call it inside the client block that made the
 * request; `docs/standards/testing-standard.md` says why.
 */
fun assertOAuthError(
    refusal: HttpClientResponseException,
    status: Int,
    error: String,
    message: String,
) = assertRefusal(refusal.status.code, bodyOf(refusal), "error", status, error, message)

/**
 * Asserts [response] refused with HTTP [status] in the ordinary error body, and that its `error_code` is exactly
 * [errorCode], reporting [message] when it did not. A refusal on the token, the introspection or the revocation
 * endpoint is answered in the body RFC 6749 defines whatever refused it, and is [assertOAuthError]'s.
 */
fun assertError(
    response: HttpResponse<String>,
    status: Int,
    errorCode: String,
    message: String,
) = assertRefusal(response.statusCode(), response.body(), "error_code", status, errorCode, message)

/**
 * [assertError] for a refusal the generated client threw. Call it inside the client block that made the request;
 * `docs/standards/testing-standard.md` says why.
 */
fun assertError(
    refusal: HttpClientResponseException,
    status: Int,
    errorCode: String,
    message: String,
) = assertRefusal(refusal.status.code, bodyOf(refusal), "error_code", status, errorCode, message)

/**
 * Asserts a refusal answered [actualStatus] equal to [status] and carries [code] in the member [codeMember] of
 * [body], reporting [message] when it does not.
 */
private fun assertRefusal(
    actualStatus: Int,
    body: String,
    codeMember: String,
    status: Int,
    code: String,
    message: String,
) {
    assertEquals(status, actualStatus, "$message, body=$body")
    assertEquals(
        code,
        JSONObjectUtils.parse(body)[codeMember],
        "$message — the refusal should name $code, body=$body",
    )
}

private fun bodyOf(refusal: HttpClientResponseException): String =
    refusal.response.getBody(String::class.java).orElse("")
