package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminInteractiveFlowSessionSecurityContextResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.encode
import com.sympauthy.it.httpGet
import com.sympauthy.it.location
import com.sympauthy.it.queryParam
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **where an interactive flow session was driven from, as the session accumulates it and
 * as the admin API publishes it.**
 *
 * What is being proved is the sequence: the places are written by one surface, request after request, read
 * back through another, and consumed by the flow's own completion. A session driven from one place for
 * several requests is one entry counting them; a credential proof stamps that entry; completing the flow
 * folds the proven one into the person's record and leaves the session holding none. No double reproduces
 * that — it is three controllers, a scheduled write on every request and a transaction boundary at the end.
 *
 * Source: [sympauthy#459](https://github.com/sympauthy/sympauthy/issues/459) — recording where every
 * interaction with an interactive flow was observed from.
 */
@Tag("feature")
class InteractiveFlowSessionPlacesFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a session counts the place it is driven from and gives it up on {0}")
    @EnumSource(Database::class)
    fun sessionCountsThePlaceItIsDrivenFromAndGivesItUp(database: Database) {
        withAdminContainer(database, "openid", "admin:interactive-flow-sessions:read") { sympauthy, registry ->
            val adminToken = signUpFirstAdmin(sympauthy, registry)

            val signInPage = startAuthorization(sympauthy, registry)
            val state = queryParam(signInPage, "state") ?: fail("the redirect carried no state: $signInPage")
            val signInStep = "${sympauthy.baseUrl}/api/v1/flow/sign-in?state=${encode(state)}"
            repeat(2) { assertEquals(200, httpGet(signInStep, headers = agent(AGENT)).statusCode()) }

            val sessionId = ongoingSessionId(sympauthy, adminToken)
            val stalled = places(sympauthy, adminToken, sessionId)
            val place = stalled.singleOrNull()
                ?: fail("a session driven from one place should hold one entry: $stalled")
            // The authorize request that created the session, and the two that asked for the sign-in step.
            assertEquals(3, place.observationCount, "the entry should count every request from that place")
            assertEquals(AGENT, place.userAgent, "the entry should carry the agent those requests claimed")
            assertNull(place.provenDate, "nothing has proven a credential on this session yet")

            val result = registry.newFlow()
                .withSignInHandler { Credentials.of(ADMIN_EMAIL, DEFAULT_PASSWORD) }
                .driveFrom(signInPage, registry.redirectUri(), registry.redirectUri())
                .drive()
            assertEquals(FlowOutcome.SUCCESS, result.outcome(), "the flow should complete")
            assertNotNull(result.terminalParam("code"), "completing should hand the client a code")

            val completed = places(sympauthy, adminToken, sessionId)
            assertTrue(
                completed.isEmpty(),
                "completing folds the proven place into the person's record and consumes them all, was: " +
                    "$completed",
            )
        }
    }

    /**
     * Starts an authorization from [AGENT] and answers the page the `303` sends the end-user to, which
     * carries the signed state the flow endpoints are driven with.
     */
    private fun startAuthorization(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
    ): String {
        val authorize = httpGet(authorizeUrl(sympauthy, registry), headers = agent(AGENT))
        assertEquals(303, authorize.statusCode(), "authorize should redirect to the first step")
        return authorize.location ?: error("authorize 303 had no Location")
    }

    /** The places the session holds, as its own collection publishes them: most recently seen first. */
    private fun places(
        sympauthy: SympauthyContainer,
        token: String,
        sessionId: UUID,
    ): List<AdminInteractiveFlowSessionSecurityContextResource> = withApiClient(sympauthy, token = token) { ctx ->
        ctx.getBean(AdminApi::class.java).listInteractiveFlowSessionSecurityContexts(sessionId).block()
    }?.securityContexts ?: fail("the places of session $sessionId should be readable")

    private fun agent(userAgent: String) = mapOf("User-Agent" to userAgent)

    private companion object {
        /** The agent the raw requests claim, so all of them are one place. */
        const val AGENT = "integration-test/1.0"
    }
}
