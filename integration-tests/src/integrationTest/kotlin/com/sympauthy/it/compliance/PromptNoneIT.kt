package com.sympauthy.it.compliance

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Compliance scenario — **an authorization request carrying `prompt=none` is answered at the client's
 * `redirect_uri`, and the end-user is shown no page.**
 *
 * Risk: a client sends `prompt=none` from a hidden iframe or a background redirect to learn whether the end-user
 * can be signed in silently. A server that showed the sign-in page or the error page would leave that client
 * waiting until it gave up. This server keeps no session between authorizations, so it can never sign anybody in
 * without a page: an otherwise valid request is answered `login_required`, one refused for another parameter is
 * answered with that refusal, and `none` beside another value is answered `invalid_request` — each a `303` to
 * `redirect_uri` with the client `state` and no `code`. A request whose client is unknown still goes to the error
 * page, since its `redirect_uri` cannot be validated. `login` asks for nothing more than the sign-in every
 * authorization starts with, so it is served as a request without `prompt`.
 *
 * Source: [OpenID Connect Core 1.0 §3.1.2.1](https://openid.net/specs/openid-connect-core-1_0.html#AuthRequest)
 * and [§3.1.2.6](https://openid.net/specs/openid-connect-core-1_0.html#AuthError).
 */
@Tag("compliance")
class PromptNoneIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "prompt=none is answered at the redirect_uri without a page on {0}")
    @EnumSource(Database::class)
    fun promptNoneIsAnsweredAtTheRedirectUri(database: Database) {
        withContainer(database) { sympauthy, registry ->
            fun assertAnsweredAtRedirectUri(params: Map<String, String>, error: String) {
                val authorize = withFlowClient(sympauthy) { it.get(authorizeUrl(sympauthy, registry, params)) }
                assertEquals(303, authorize.status, "authorize should redirect the browser for $params")
                val redirect = authorize.location ?: error("authorize should name where the browser goes")
                assertTrue(
                    redirect.startsWith(registry.redirectUri()),
                    "$params should be answered at the client redirect_uri, was: $redirect",
                )
                assertEquals(error, queryParam(redirect, "error"), "$params should be answered $error")
                assertEquals(CLIENT_STATE, queryParam(redirect, "state"), "the client state must be echoed back")
                assertNull(queryParam(redirect, "code"), "no authorization code may be issued, was: $redirect")
            }

            assertAnsweredAtRedirectUri(mapOf("prompt" to "none"), "login_required")
            assertAnsweredAtRedirectUri(mapOf("prompt" to "none none"), "login_required")
            assertAnsweredAtRedirectUri(mapOf("prompt" to "none", "scope" to "openid unknown"), "invalid_scope")
            assertAnsweredAtRedirectUri(mapOf("prompt" to "none", "max_age" to "-1"), "invalid_request")
            assertAnsweredAtRedirectUri(mapOf("prompt" to "none login"), "invalid_request")
            assertAnsweredAtRedirectUri(mapOf("prompt" to "none foo"), "invalid_request")
            assertAnsweredAtRedirectUri(
                mapOf("prompt" to "none login", "scope" to "openid unknown"),
                "invalid_scope",
            )

            val unknownClient = withFlowClient(sympauthy) {
                it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "none", "client_id" to "unknown")))
            }
            assertEquals(303, unknownClient.status, "authorize should redirect the browser for an unknown client")
            assertFalse(
                unknownClient.location.orEmpty().startsWith(registry.redirectUri()),
                "an unknown client must never be answered at a redirect_uri, was: ${unknownClient.location}",
            )

            val login = withFlowClient(sympauthy) {
                it.get(authorizeUrl(sympauthy, registry, mapOf("prompt" to "login select_account")))
            }
            assertEquals(303, login.status, "authorize should redirect the browser to the first flow step")
            assertFalse(
                login.location.orEmpty().startsWith(registry.redirectUri()),
                "prompt=login should be shown the sign-in page, was: ${login.location}",
            )
            internalState(login)
        }
    }
}
