package com.sympauthy.it.security

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Security scenario — **once a flow has ended, its signed state drives it no more: the state of a cancelled
 * flow is refused as no longer ongoing, and the state of a completed one does not hand its authorization
 * code out again.**
 *
 * Risk: the signed internal state travels in URLs and the `Authorization: State` header, so it can leak
 * (browser history, logs, a shared link), and it outlives the flow. If a cancelled session could still be
 * advanced, an attacker holding the state could complete an authorization the person had explicitly
 * declined. A state that still led to the client redirect after completion would hand the code to whoever
 * replays it, and send the client a code it already exchanged. Answering a repeated request on a completed
 * flow with a protocol error instead would leave the flow pages with nowhere to send a person who reloaded or
 * submitted twice, so it is sent to the error page.
 *
 * The first scenario starts an authorization, leaves it through the `cancel_url` its sign-in step offers,
 * then replays the same state against a state-secured step that requires an ongoing session
 * (`GET /api/v1/flow/mfa/challenge`): it is rejected with `400 ctrl.flow.not_ongoing`. The second signs a
 * person up, which completes the authorization and hands the code to that request, then submits the sign-up
 * again and reloads the sign-in step with the same state. Both answer a `redirect_url` to the error page and
 * carry no code, and the error page answers `auth.interactive_flow_session.already_completed` — the session
 * was left completed rather than failed.
 *
 * Source: [sympauthy#289](https://github.com/sympauthy/sympauthy/pull/289), which made cancellation a
 * terminal state of a flow, [sympauthy#709](https://github.com/sympauthy/sympauthy/issues/709), which lets a
 * person leave any flow through its `cancel_url`, and
 * [sympauthy#536](https://github.com/sympauthy/sympauthy/issues/536).
 */
@Tag("security")
class FlowStateReplaySecurityIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the state of a cancelled flow cannot be replayed on {0}")
    @EnumSource(Database::class)
    fun stateOfACancelledFlowCannotBeReplayed(database: Database) {
        withContainer(database) { sympauthy, registry ->
            val internalState = withFlowClient(sympauthy) { flow ->
                internalState(flow.get(authorizeUrl(sympauthy, registry)))
            }

            withApiClient(sympauthy, state = internalState) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                val cancelUrl = checkNotNull(flowApi.getSignInConfiguration().block()?.cancelUrl) {
                    "the sign-in step should offer a cancel_url"
                }
                assertEquals(303, withFlowClient(sympauthy) { it.get(cancelUrl) }.status)

                val message = "replaying the state of a cancelled flow must be rejected as no longer ongoing"
                val replay = assertThrows<HttpClientResponseException>(message) {
                    flowApi.getChallengeRedirect().block()
                }
                assertError(replay, 400, "ctrl.flow.not_ongoing", message)
            }
        }
    }

    @ParameterizedTest(name = "the state of a completed flow does not hand its code out again on {0}")
    @EnumSource(Database::class)
    fun stateOfACompletedFlowDoesNotHandItsCodeOutAgain(database: Database) {
        withContainer(database) { sympauthy, registry ->
            val internalState = withFlowClient(sympauthy) { flow ->
                internalState(flow.get(authorizeUrl(sympauthy, registry)))
            }
            val errorPage = "${registry.frontendUrl()}/error"

            withApiClient(sympauthy, state = internalState) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val clientRedirect = flowApi.signUp(signUpInput()).block()?.redirectUrl
                assertNotNull(clientRedirect, "the sign-up should complete the flow")
                assertNotNull(queryParam(clientRedirect!!, "code"), "the client redirect should carry the code")

                val resubmitted = flowApi.signUp(signUpInput()).block()?.redirectUrl
                val reloaded = flowApi.getSignInConfiguration().block()?.redirectUrl
                for (redirect in listOf(resubmitted, reloaded)) {
                    val repeated = checkNotNull(redirect) { "a repeated request should be answered a redirect_url" }
                    assertTrue(repeated.startsWith(errorPage), "expected the error page, was: $repeated")
                    assertNull(queryParam(repeated, "code"), "the code must not be handed out again: $repeated")
                }

                val error = checkNotNull(flowApi.getError().block()) { "the error page should be answered" }
                assertEquals("auth.interactive_flow_session.already_completed", error.errorCode)
                assertNull(error.redirectUrl, "the error page must not redirect to itself")
            }
        }
    }

    /**
     * The sign-up [credentials] as the generated resource carries them. It is a map of the identifier claims
     * beside a declared password, and serializes as the map alone, so the password goes in it too.
     */
    private fun signUpInput() = SignUpInputResource(password = credentials().getValue("password"))
        .apply { putAll(credentials()) }
}
