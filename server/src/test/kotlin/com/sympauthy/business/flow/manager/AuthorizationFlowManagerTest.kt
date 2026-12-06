package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.NonInteractiveAuthorizationFlow
import com.sympauthy.config.client.ClientTemplate
import com.sympauthy.config.client.EnabledClientTemplatesConfig
import com.sympauthy.config.flow.EnabledAuthorizationFlowsConfig
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.URI

class AuthorizationFlowManagerTest {

    private val bundledFlow = interactiveFlow("bundled")

    @Test
    fun `findInteractiveFlowByIdOrNull - Returns InteractiveFlow when found`() {
        val flow = interactiveFlow("test-flow-id")

        val result = manager(flow).findInteractiveFlowByIdOrNull("test-flow-id")

        assertSame(flow, result)
    }

    @Test
    fun `findInteractiveFlowByIdOrNull - Returns null when id is null`() {
        assertNull(manager().findInteractiveFlowByIdOrNull(null))
    }

    @Test
    fun `findInteractiveFlowByIdOrNull - Returns null when flow is not found`() {
        assertNull(manager().findInteractiveFlowByIdOrNull("non-existent-flow-id"))
    }

    @Test
    fun `findInteractiveFlowByIdOrNull - Returns null when flow is not a InteractiveFlow`() {
        val nonInteractiveFlow = NonInteractiveAuthorizationFlow("non-web-flow-id")

        assertNull(manager(nonInteractiveFlow).findInteractiveFlowByIdOrNull("non-web-flow-id"))
    }

    @Test
    fun `findInteractiveFlowById - Returns InteractiveFlow when found`() {
        val flow = interactiveFlow("test-flow-id")

        val result = manager(flow).findInteractiveFlowById("test-flow-id")

        assertSame(flow, result)
    }

    @Test
    fun `findInteractiveFlowById - Throws BusinessException when flow is not found or not a InteractiveFlow`() {
        val manager = manager(NonInteractiveAuthorizationFlow("non-web-flow-id"))

        listOf("non-existent-flow-id", "non-web-flow-id").forEach { flowId ->
            val exception = assertThrows<BusinessException> {
                manager.findInteractiveFlowById(flowId)
            }

            assertEquals("flow.web.invalid_flow", exception.detailsId)
            assertEquals(flowId, exception.values["flowId"])
            assertFalse(exception.recoverable)
        }
    }

    @Test
    fun `getDefaultInteractiveFlow - Returns template flow when default template has a InteractiveFlow`() = runTest {
        val templateFlow = interactiveFlow("template")

        val result = manager(defaultTemplateFlow = templateFlow).getDefaultInteractiveFlow()

        assertSame(templateFlow, result)
    }

    @Test
    fun `getDefaultInteractiveFlow - Falls back to bundled flow when no default template`() = runTest {
        val manager = AuthorizationFlowManager(
            authorizationFlowsConfig = EnabledAuthorizationFlowsConfig(bundledFlow, emptyList()),
            uncheckedClientTemplatesConfig = flowOf(EnabledClientTemplatesConfig(emptyMap()))
        )

        assertSame(bundledFlow, manager.getDefaultInteractiveFlow())
    }

    @Test
    fun `getDefaultInteractiveFlow - Falls back to bundled flow when template flow is not InteractiveFlow`() =
        runTest {
            val templateFlow = NonInteractiveAuthorizationFlow("template")

            val result = manager(defaultTemplateFlow = templateFlow).getDefaultInteractiveFlow()

            assertSame(bundledFlow, result)
        }

    @Test
    fun `getDefaultInteractiveFlow - Falls back to bundled flow when template has no authorizationFlow`() = runTest {
        val result = manager(defaultTemplateFlow = null).getDefaultInteractiveFlow()

        assertSame(bundledFlow, result)
    }

    /**
     * A manager serving [configuredFlows] beside the bundled flow, whose default client template names
     * [defaultTemplateFlow].
     */
    private fun manager(
        vararg configuredFlows: AuthorizationFlow,
        defaultTemplateFlow: AuthorizationFlow? = null
    ): AuthorizationFlowManager {
        val template = ClientTemplate(
            id = "default",
            audienceId = null,
            public = null,
            allowedGrantTypes = null,
            authorizationFlow = defaultTemplateFlow,
            allowedRedirectUris = null,
            returnUri = null,
            allowedReturnUris = null,
            allowedPostLogoutRedirectUris = null,
            allowedScopes = null,
            defaultScopes = null,
            authorizationWebhook = null
        )
        return AuthorizationFlowManager(
            authorizationFlowsConfig = EnabledAuthorizationFlowsConfig(bundledFlow, configuredFlows.toList()),
            uncheckedClientTemplatesConfig = flowOf(EnabledClientTemplatesConfig(mapOf("default" to template)))
        )
    }

    private fun interactiveFlow(id: String) = InteractiveFlow(
        id = id,
        signInUri = URI.create("https://flow.example.com/$id/sign-in"),
        collectClaimsUri = URI.create("https://flow.example.com/$id/claims"),
        validateClaimsUri = URI.create("https://flow.example.com/$id/validate"),
        errorUri = URI.create("https://flow.example.com/$id/error")
    )
}
