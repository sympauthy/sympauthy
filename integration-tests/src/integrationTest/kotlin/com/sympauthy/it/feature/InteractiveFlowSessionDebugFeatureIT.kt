package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminInteractiveFlowSessionDebugInformationResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.httpGet
import com.sympauthy.it.location
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.LocalDateTime
import java.util.UUID

/**
 * Feature scenario — **what an authorization says about the session it ran in, as the admin API publishes it
 * in the session's own `debug` list.**
 *
 * An authorization is driven to its end, and the date of its consent is read back from the session's `debug`
 * list, written as a string. The value is held untyped on its way to the wire, so what reaches it is chosen at
 * runtime — which a native image decides without the reflection a JVM has, and a unit test cannot reach.
 *
 * Source: [sympauthy#687](https://github.com/sympauthy/sympauthy/issues/687) — describing an authorization
 * step's request with codes the interface labels.
 */
@Tag("feature")
class InteractiveFlowSessionDebugFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "an authorization publishes the date of its consent as a string on {0}")
    @EnumSource(Database::class)
    fun authorizationPublishesTheDateOfItsConsentAsAString(database: Database) {
        withAdminContainer(database, "openid", "admin:interactive-flow-sessions:read") { sympauthy, registry ->
            val adminToken = signUpFirstAdmin(sympauthy, registry)

            val authorize = httpGet(authorizeUrl(sympauthy, registry))
            assertEquals(303, authorize.statusCode(), "authorize should redirect to the first step")
            val signInPage = authorize.location ?: error("authorize 303 had no Location")
            val sessionId = ongoingSessionId(sympauthy, adminToken)

            val result = registry.newFlow()
                .withSignInHandler { Credentials.of(ADMIN_EMAIL, DEFAULT_PASSWORD) }
                .driveFrom(signInPage, registry.redirectUri(), registry.redirectUri())
                .drive()
            assertEquals(FlowOutcome.SUCCESS, result.outcome(), "the flow should complete")

            val consentedAt = oauth2Debug(sympauthy, adminToken, sessionId).entry("consented_at")
            val written = consentedAt.value as? String
                ?: fail("a date should be written as a string, was: ${consentedAt.value}")
            LocalDateTime.parse(written)
        }
    }

    private fun List<AdminInteractiveFlowSessionDebugInformationResource>.entry(code: String) =
        singleOrNull { it.code == code }
            ?: fail("the authorization should publish $code, published: ${map { it.code }}")

    /** The entries the session's authorization holds of its own, as the session's page publishes them. */
    private fun oauth2Debug(
        sympauthy: SympauthyContainer,
        token: String,
        sessionId: UUID,
    ): List<AdminInteractiveFlowSessionDebugInformationResource> {
        val detail = withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).getInteractiveFlowSession(sessionId).block()
        } ?: fail("session $sessionId should be readable")
        return detail.debug
    }
}
