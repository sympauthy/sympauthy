package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.DEFAULT
import com.sympauthy.config.client.ClientTemplatesConfig
import com.sympauthy.config.client.orThrow
import com.sympauthy.config.flow.AuthorizationFlowsConfig
import com.sympauthy.config.flow.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * Manager providing methods shared between all types of end-user authorization flows: the configured flows serving
 * the pages of every type of interactive flow.
 * This does not handle client authentication (e.g. client_credentials).
 */
@Singleton
class AuthorizationFlowManager(
    @Inject private val authorizationFlowsConfig: AuthorizationFlowsConfig,
    @Inject private val uncheckedClientTemplatesConfig: Flow<ClientTemplatesConfig>
) {

    /**
     * The interactive flow bundled with this authorization server.
     */
    private val bundledInteractiveFlow: InteractiveFlow
        get() = authorizationFlowsConfig.orThrow().bundledFlow

    /**
     * Return the [AuthorizationFlow] identified by [id] or null.
     */
    fun findByIdOrNull(id: String): AuthorizationFlow? {
        return authorizationFlowsConfig.orThrow().flows
            .firstOrNull { it.id == id }
    }

    /**
     * Return the default [InteractiveFlow].
     *
     * First checks the default client template for an authorization flow, then falls back
     * to the interactive flow bundled with this authorization server.
     */
    suspend fun getDefaultInteractiveFlow(): InteractiveFlow {
        val templateFlow = uncheckedClientTemplatesConfig.orThrow()
            .templates[DEFAULT]?.authorizationFlow
        if (templateFlow is InteractiveFlow) {
            return templateFlow
        }
        return bundledInteractiveFlow
    }

    /**
     * Return the [InteractiveFlow] identified by [id].
     * Return null if not found or if not of type [InteractiveFlow].
     */
    fun findInteractiveFlowByIdOrNull(id: String?): InteractiveFlow? {
        val authorizationFlow = id?.let(::findByIdOrNull)
        return authorizationFlow as? InteractiveFlow
    }

    /**
     * Return the [InteractiveFlow] identified by [id].
     * Otherwise, throw an unrecoverable [BusinessException] with detailsId ```flow.web.invalid_flow```.
     */
    fun findInteractiveFlowById(id: String?): InteractiveFlow {
        return findInteractiveFlowByIdOrNull(id) ?: throw businessExceptionOf(
            detailsId = "flow.web.invalid_flow",
            "flowId" to (id ?: "null")
        )
    }
}
