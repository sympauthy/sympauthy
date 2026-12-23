package com.sympauthy.it.feature

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.flow.FlowStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **an authorization asks for the second factor right after the sign-up, before the claims.**
 *
 * TOTP is enabled and required, and `name` is required, which the `profile` scope the client asks for brings onto
 * the claims step. A person signs up, is sent to enroll TOTP, enrolls, and only then gives the claim. The second
 * factor being required, the enrollment is the TOTP enrollment page itself: the flow driver would skip an optional
 * one on its selection page without recording it.
 *
 * Source: [sympauthy#821](https://github.com/sympauthy/sympauthy/issues/821) — letting any flow reuse sign-in,
 * sign-up and claims as steps of their own, and asking an authorization's second factor before its claims.
 */
@Tag("feature")
class SecondFactorBeforeClaimsFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a sign-up is asked for the second factor before the claims on {0}")
    @EnumSource(Database::class)
    fun signUpIsAskedForTheSecondFactorBeforeTheClaims(database: Database) {
        withContainer(database, extraConfig = secondFactorAndClaimConfig(), scopes = SCOPES) { _, registry ->
            val flow = registry.newFlow()
                .withSignUpHandler { credentials() }
                .withClaimsHandler { requested -> requested.associate { it.id() to NAME } }
            flow.run()

            val pages = flow.stepTypes()
            assertEquals(
                FlowStep.Type.SIGN_UP, pages.getOrNull(pages.indexOf(FlowStep.Type.MFA) - 1),
                "the enrollment should be asked for right after the sign-up, was: $pages",
            )
            assertTrue(
                pages.indexOf(FlowStep.Type.MFA) in 0 until pages.indexOf(FlowStep.Type.CLAIMS),
                "the enrollment should be asked for before the claims, was: $pages",
            )
        }
    }

    /**
     * TOTP enabled and required, `name` required, and the client allowed and defaulted to the `profile` scope that
     * brings `name` onto the claims step. The base configuration allows the client `openid` alone and defaults it
     * to the same, so both lists are overridden with the pair.
     */
    private fun secondFactorAndClaimConfig(): Map<String, Any> = mapOf(
        "claims" to mapOf("name" to mapOf("enabled" to true, "required" to true)),
        "mfa" to mapOf("required" to true, "totp" to mapOf("enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
    )

    private companion object {
        const val NAME = "Ada Lovelace"

        val SCOPES = listOf("openid", "profile")
    }
}
