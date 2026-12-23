package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminInteractiveFlowSessionDebugInformationResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.DatabaseFixture
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.FlowOutcome
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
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
        withCustomContainer(
            database,
            build = { fixture, registry -> adminReadingContainer(fixture, registry) },
        ) { sympauthy, registry ->
            val adminToken = signUpFirstAdmin(sympauthy, registry, ADMIN_EMAIL)

            val authorize = httpGet(authorizeUrl(sympauthy, registry))
            assertEquals(303, authorize.statusCode(), "authorize should redirect to the first step")
            val signInPage = authorize.headers().firstValue("Location")
                .orElseGet { error("authorize 303 had no Location") }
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

    /**
     * The identifier of the one session still ongoing, which is the authorization just started: the admin's
     * own sign-up completed before it.
     */
    private fun ongoingSessionId(sympauthy: SympauthyContainer, token: String): UUID {
        val listed = withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java)
                .listInteractiveFlowSessions(filter = mutableMapOf("status" to "ongoing"))
                .block()
        } ?: fail("the listing should answer")
        return listed.sessions.singleOrNull()?.id
            ?: fail("exactly one session should be ongoing, were: ${listed.sessions.map { it.id }}")
    }

    /**
     * The admin-enabled container for [registry]: password auth, the first-admin bootstrap, and an admin
     * client whose flow token is granted the scope the session pages are gated on.
     */
    private fun adminReadingContainer(
        fixture: DatabaseFixture,
        registry: InteractiveFlowRegistry,
    ): SympauthyContainer = container(fixture, passwordAuthConfig(), registry)
        .withAdmin()
        .withAdminClient(registry, "openid", "admin:interactive-flow-sessions:read")


    private companion object {
        const val ADMIN_EMAIL = "admin@example.com"
    }
}
