package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SessionContextResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **a client names the languages its sign-in is shown in with `ui_locales`, and the
 * pages read them, with the client, from the session context.**
 *
 * An authorization request carrying `ui_locales` is driven to the step it lands on, and the context of its
 * state is read through the generated client: it answers the tags as the client wrote them and in its order,
 * beside the client that sent them. The sequence is what takes the whole instance: the authorize endpoint
 * keeps the languages, and the flow API hands them back.
 *
 * Source: [#787](https://github.com/sympauthy/sympauthy/issues/787).
 */
@Tag("feature")
class UiLocalesFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the context answers the ui_locales and the client of an authorization on {0}")
    @EnumSource(Database::class)
    fun contextAnswersTheUiLocalesAndTheClientOfAnAuthorization(database: Database) {
        withContainer(database) { sympauthy, registry ->
            val (state, context) = authorizeThenReadContext(sympauthy, registry, "fr-CA fr en")

            assertNull(errorCodeOf(sympauthy, state), "the request should not fail")
            assertEquals(listOf("fr-CA", "fr", "en"), context.uiLocales)
            assertEquals(registry.clientId(), context.client?.id, "the context should name the client")
        }
    }

    /** The state the authorization request carrying [uiLocales] is answered with, and its context. */
    private fun authorizeThenReadContext(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        uiLocales: String,
    ): Pair<String, SessionContextResource> {
        val authorize = withFlowClient(sympauthy) { flow ->
            flow.get(authorizeUrl(sympauthy, registry, mapOf("ui_locales" to uiLocales)))
        }
        val state = internalState(authorize)
        return state to readContext(sympauthy, state)
    }

    /** The code the error page answers for [state], or null where the session it names has not failed. */
    private fun errorCodeOf(sympauthy: SympauthyContainer, state: String): String? =
        withApiClient(sympauthy, state = state) { ctx ->
            ctx.getBean(FlowApi::class.java).getError().block()?.errorCode
        }

    private fun readContext(sympauthy: SympauthyContainer, state: String): SessionContextResource =
        withApiClient(sympauthy, state = state) { ctx ->
            checkNotNull(ctx.getBean(FlowApi::class.java).getContext().block()) { "the context should answer" }
        }
}
