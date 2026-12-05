package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminInteractiveFlowSessionDetailResourceFlowType
import com.sympauthy.api.client.model.AdminInteractiveFlowSessionStepProgressResourceStep
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.flow.FlowStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **an authorization asks for the second factor right after the sign-up, before the
 * claims, and an operator reads the session as a type of flow and the steps it went through.**
 *
 * A person signs up through an invitation where TOTP is enabled and not required, and a claim of the client's
 * audience is required: they are offered the enrollment, skip it, and only then give the claim. The admin API
 * then names the session's type `oauth2_authorize`, lists its steps in the order the person went through them,
 * finds it among the sessions carrying the `claims` step, and publishes what the authorization holds of its own
 * in the session's `debug` list.
 *
 * Source: [sympauthy#821](https://github.com/sympauthy/sympauthy/issues/821) — letting any flow reuse sign-in,
 * sign-up and claims as steps of their own, and asking an authorization's second factor before its claims.
 */
@Tag("feature")
class SecondFactorBeforeClaimsFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a sign-up is offered the second factor before the claims on {0}")
    @EnumSource(Database::class)
    fun offersTheSecondFactorBeforeTheClaims(database: Database) {
        withCustomContainer(
            database,
            build = { fixture, registry ->
                container(fixture, secondFactorAndClaimConfig(), registry)
                    .withAdmin()
                    .withAdminClient(registry, "openid", "profile", "admin:interactive-flow-sessions:read")
            },
        ) { sympauthy, registry ->
            val flow = registry.newFlow()
                .withInvitationToken(sympauthy.getBootstrapInvitationToken("first-admin"))
                .withSignUpHandler { credentials(ADMIN_EMAIL) }
                .withClaimsHandler { requested -> requested.associate { it.id() to NAME } }
            val result = flow.run()

            val pages = flow.stepTypes()
            assertEquals(FlowStep.Type.SIGN_UP, pages.first(), "an invitation sends the person to sign up")
            assertTrue(
                pages.indexOf(FlowStep.Type.MFA) in 0 until pages.indexOf(FlowStep.Type.CLAIMS),
                "the enrollment should be offered before the claims, was: $pages",
            )

            val token = exchange(sympauthy, registry, result).accessToken
            val listed = withApiClient(sympauthy, token = token) { ctx ->
                ctx.getBean(AdminApi::class.java)
                    .listInteractiveFlowSessions(
                        filter = mutableMapOf("flow_type" to "oauth2_authorize", "step" to "claims")
                    )
                    .block()
            } ?: fail("the listing should answer")
            val sessionId = listed.sessions.singleOrNull()?.id
                ?: fail("the authorization should be the one session carrying the claims step: ${listed.sessions}")

            val detail = withApiClient(sympauthy, token = token) { ctx ->
                ctx.getBean(AdminApi::class.java).getInteractiveFlowSession(sessionId).block()
            } ?: fail("session $sessionId should be readable")
            assertEquals(AdminInteractiveFlowSessionDetailResourceFlowType.OAUTH2_AUTHORIZE, detail.flowType)
            assertEquals(
                listOf(
                    AdminInteractiveFlowSessionStepProgressResourceStep.SIGN_UP,
                    AdminInteractiveFlowSessionStepProgressResourceStep.MFA_ENROLLMENT,
                    AdminInteractiveFlowSessionStepProgressResourceStep.TOTP_ENROLLMENT,
                    AdminInteractiveFlowSessionStepProgressResourceStep.CLAIMS,
                    AdminInteractiveFlowSessionStepProgressResourceStep.CLAIMS_VALIDATION,
                ),
                detail.steps.map { it.step },
                "the second factor should come right after the sign-up, before the claims",
            )
            assertEquals(
                registry.clientId(),
                detail.debug.singleOrNull { it.code == "client_id" }?.value,
                "the authorization's request should be published in the session's own debug list",
            )
        }
    }

    /**
     * Password auth with an email identifier, TOTP enabled and required, and `name` required, which the `profile`
     * scope the admin client asks for brings onto the claims step. Required, so the enrollment is the TOTP
     * enrollment page itself: the flow driver skips an optional enrollment on its selection page without
     * recording it.
     */
    private fun secondFactorAndClaimConfig(): Map<String, Any> = passwordAuthConfig() and mapOf(
        "claims" to mapOf("name" to mapOf("enabled" to true, "required" to true)),
        "mfa" to mapOf("required" to true, "totp" to mapOf("enabled" to true)),
    )

    private companion object {
        const val ADMIN_EMAIL = "admin@example.com"
        const val NAME = "Ada Lovelace"
    }
}
