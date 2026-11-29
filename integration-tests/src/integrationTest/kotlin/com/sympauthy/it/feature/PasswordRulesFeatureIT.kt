package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **a password a person chooses at sign-up is held to the length rules the deployment
 * configures, and the sign-up step publishes them.**
 *
 * The minimum comes from the shipped `default` environment, which every scenario boots under, so a
 * deployment writing nothing under `auth.by-password` beyond `enabled` holds a new password to 15
 * characters. The sign-up step's password configuration carries the rules as codes, the sign-in step's
 * carries none, and a password breaking one is refused under that rule's code; a password absent or blank
 * is refused as missing. A maximum appears in the rules, and refuses, only once a deployment writes one.
 *
 * Issue: [#192](https://github.com/sympauthy/sympauthy/issues/192), and `docs/design/passwords.md`.
 */
@Tag("feature")
class PasswordRulesFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a sign-up password is held to the shipped minimum on {0}")
    @EnumSource(Database::class)
    fun holdsASignUpPasswordToTheShippedMinimum(database: Database) {
        withContainer(database) { sympauthy, registry ->
            withFlowState(sympauthy, registry) { flowApi ->
                val signUpRules = flowApi.getSignUpConfiguration().block()?.password?.passwordRules
                assertEquals(
                    listOf(Triple("min_length", "integer", 15)),
                    signUpRules?.map { Triple(it.code, it.type.value, (it.value as Number).toInt()) },
                    "the sign-up step publishes the shipped minimum"
                )
                assertNull(
                    flowApi.getSignInConfiguration().block()?.password?.passwordRules,
                    "the sign-in step publishes no rule"
                )

                assertRefused(flowApi, "a".repeat(14), "flow.password.too_short")
                assertRefused(flowApi, null, "flow.password.sign_up.missing_password")
                assertRefused(flowApi, "", "flow.password.sign_up.missing_password")
                assertRefused(flowApi, " ".repeat(20), "flow.password.sign_up.missing_password")

                assertNotNull(
                    flowApi.signUp(signUpInput("a".repeat(15))).block()?.redirectUrl,
                    "a password as long as the minimum signs the person up"
                )
            }
        }
    }

    @ParameterizedTest(name = "a sign-up password is held to a configured maximum on {0}")
    @EnumSource(Database::class)
    fun holdsASignUpPasswordToAConfiguredMaximum(database: Database) {
        val maximum = mapOf("auth" to mapOf("by-password" to mapOf("max-length" to 128)))
        withContainer(database, extraConfig = maximum) { sympauthy, registry ->
            withFlowState(sympauthy, registry) { flowApi ->
                val signUpRules = flowApi.getSignUpConfiguration().block()?.password?.passwordRules
                assertEquals(
                    listOf("min_length" to 15, "max_length" to 128),
                    signUpRules?.map { it.code to (it.value as Number).toInt() },
                    "the sign-up step publishes the configured maximum after the minimum"
                )

                assertRefused(flowApi, "a".repeat(129), "flow.password.too_long")

                assertNotNull(
                    flowApi.signUp(signUpInput("a".repeat(128))).block()?.redirectUrl,
                    "a password as long as the maximum signs the person up"
                )
            }
        }
    }

    private fun withFlowState(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        block: (FlowApi) -> Unit,
    ) {
        val internalState = withFlowClient(sympauthy) { flow ->
            internalState(flow.get(authorizeUrl(sympauthy, registry)))
        }
        withApiClient(sympauthy, state = internalState) { ctx -> block(ctx.getBean(FlowApi::class.java)) }
    }

    private fun assertRefused(flowApi: FlowApi, password: String?, errorCode: String) {
        val refusal = assertThrows<HttpClientResponseException> { flowApi.signUp(signUpInput(password)).block() }
        assertError(refusal, 400, errorCode, "a sign-up with this password is refused")
    }

    /**
     * The sign-up [credentials] under [password], as the generated resource carries them. It is a map of the
     * identifier claims beside a declared password, and serializes as the map alone, so the password goes in it
     * too — and is left out of it where [password] is null.
     */
    private fun signUpInput(password: String?) = SignUpInputResource(password = password).apply {
        put("email", DEFAULT_EMAIL)
        password?.let { put("password", it) }
    }
}
