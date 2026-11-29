package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **the length rules a deployment configures reach the sign-up step it publishes them on,
 * and a sign-up posting no password is refused as one missing.**
 *
 * The minimum comes from the shipped `default` environment, which every scenario boots under, and a maximum
 * from a deployment's own file: either way the key is bound, parsed and published before a page reads it,
 * which no unit test covers end to end. A sign-up posting no `password` was refused as a malformed body
 * before sign-up ran; it now reaches sign-up and is answered there, which only a request through the
 * generated client shows. Which refusal answers which password, and what the steps publish of the rules the
 * configuration hands them, are the managers' and the controllers' own, and their unit tests hold them.
 *
 * Issue: [#192](https://github.com/sympauthy/sympauthy/issues/192), and `docs/design/passwords.md`.
 */
@Tag("feature")
class PasswordRulesFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the shipped minimum is published, and no password is refused as missing on {0}")
    @EnumSource(Database::class)
    fun publishesTheShippedMinimumAndRefusesNoPassword(database: Database) {
        withContainer(database) { sympauthy, registry ->
            withFlowState(sympauthy, registry) { flowApi ->
                assertEquals(
                    listOf("min_length" to "integer"),
                    flowApi.getSignUpConfiguration().block()?.password?.passwordRules
                        ?.map { it.code to it.type.value },
                    "the sign-up step publishes the shipped minimum alone"
                )

                val refusal = assertThrows<HttpClientResponseException> {
                    flowApi.signUp(SignUpInputResource(password = null).apply { put("email", DEFAULT_EMAIL) })
                        .block()
                }
                assertError(
                    refusal, 400, "flow.password.sign_up.missing_password",
                    "a sign-up posting no password is refused as one missing"
                )
            }
        }
    }

    @ParameterizedTest(name = "the sign-up step publishes a configured maximum on {0}")
    @EnumSource(Database::class)
    fun publishesAConfiguredMaximum(database: Database) {
        val maximum = mapOf("auth" to mapOf("by-password" to mapOf("max-length" to 128)))
        withContainer(database, extraConfig = maximum) { sympauthy, registry ->
            withFlowState(sympauthy, registry) { flowApi ->
                val signUpRules = flowApi.getSignUpConfiguration().block()?.password?.passwordRules
                assertEquals(
                    listOf("min_length", "max_length"),
                    signUpRules?.map { it.code },
                    "the sign-up step publishes the configured maximum after the minimum"
                )
                assertEquals(128, (signUpRules!!.last().value as Number).toInt(), "the maximum configured")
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
}
