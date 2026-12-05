package com.sympauthy.it.security

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SignInInputResource
import com.sympauthy.api.client.model.TotpEnrollInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.flow.Totp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Security scenario — **a session standing on the second-factor challenge cannot pass it through the TOTP
 * enrollment.**
 *
 * Risk: the TOTP enrollment answered any session holding an account, whichever step it stood on. On a session
 * the first factor had brought to the challenge, its `GET` handed out a new secret, and its `POST` confirmed it
 * and passed the second factor with the first factor alone. A flow route now answers only the step the session
 * stands on, or one it is served beside, and sends every other request to that step.
 *
 * This signs an account up with a TOTP enrollment, signs it in again by hand so the session stands on the
 * challenge, then asks the TOTP enrollment for a secret and posts it a code: both answer the challenge's
 * `redirect_url` and nothing else, and the challenge still waits for its code.
 *
 * Source: [sympauthy#826](https://github.com/sympauthy/sympauthy/issues/826), closing
 * [sympauthy#817](https://github.com/sympauthy/sympauthy/issues/817).
 */
@Tag("security")
class SecondFactorNotPassedOffItsStepIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the TOTP enrollment does not pass a pending challenge on {0}")
    @EnumSource(Database::class)
    fun enrollmentDoesNotPassAPendingChallenge(database: Database) {
        withContainer(database, REQUIRED_TOTP) { sympauthy, registry ->
            registry.newFlow()
                .withSignUpHandler { credentials() }
                .withTotpEnrollmentHandler { data -> Totp.code(data.secret()) }
                .run()

            val state = withFlowClient(sympauthy) { internalState(it.get(authorizeUrl(sympauthy, registry))) }
            withApiClient(sympauthy, state = state) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                val challenge = flowApi
                    .signIn(SignInInputResource(login = DEFAULT_EMAIL, password = DEFAULT_PASSWORD))
                    .block()
                    ?.redirectUrl

                val enrollment = flowApi.getEnrollmentData().block()
                assertEquals(
                    challenge,
                    enrollment?.redirectUrl,
                    "the enrollment should send the person to the challenge",
                )
                assertNull(enrollment?.secret, "the enrollment should hand out no secret beside the challenge")

                val confirmed = flowApi.confirmEnrollment(TotpEnrollInputResource(code = "000000")).block()
                assertEquals(challenge, confirmed?.redirectUrl, "confirming an enrollment should apply nothing")

                assertNull(
                    flowApi.getChallenge().block()?.redirectUrl,
                    "the challenge should still wait for its code",
                )
            }
        }
    }

    private companion object {
        /** TOTP enabled and required, so the sign-up enrolls one. */
        val REQUIRED_TOTP = mapOf("mfa" to mapOf("required" to true, "totp" to mapOf("enabled" to true)))
    }
}
