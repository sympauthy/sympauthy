package com.sympauthy.config.client

import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.audience.AudiencesConfig
import com.sympauthy.config.audience.EnabledAudiencesConfig
import com.sympauthy.config.client.ClientTemplateConfigurationProperties.Companion.DEFAULT
import com.sympauthy.config.flow.AuthorizationFlowsConfig
import com.sympauthy.config.flow.EnabledAuthorizationFlowsConfig
import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.config.receiver.ReceiversConfig
import com.sympauthy.config.scope.ScopesConfig
import com.sympauthy.config.scope.orNull
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

@Factory
class ClientsConfigFactory(
    @Inject private val clientsParser: ClientsConfigParser,
    @Inject private val clientsValidator: ClientsConfigValidator,
    @Inject private val clientTemplatesConfig: Flow<ClientTemplatesConfig>,
    @Inject private val uncheckedAudiencesConfig: AudiencesConfig,
    @Inject private val uncheckedScopesConfig: ScopesConfig,
    @Inject private val uncheckedFlowsConfig: AuthorizationFlowsConfig,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedReceiversConfig: ReceiversConfig
) {

    @Singleton
    fun provideClients(
        propertiesList: List<ClientConfigurationProperties>
    ): Flow<ClientsConfig> {
        return flow {
            // A client names an audience, scopes, a flow, receivers and the deployment's root URL. None of them
            // can be resolved from a configuration that did not build, so there is nothing to validate against.
            val templatesConfig = clientTemplatesConfig.orNull()
            val audiencesConfig = uncheckedAudiencesConfig as? EnabledAudiencesConfig
            val scopesConfig = uncheckedScopesConfig.orNull()
            val flowsConfig = uncheckedFlowsConfig as? EnabledAuthorizationFlowsConfig
            val rootUri = uncheckedUrlsConfig.getOrNull()?.root
            val receiversConfig = uncheckedReceiversConfig as? EnabledReceiversConfig
            if (templatesConfig == null || audiencesConfig == null || scopesConfig == null ||
                flowsConfig == null || rootUri == null || receiversConfig == null
            ) {
                emit(DisabledClientsConfig(emptyList()))
                return@flow
            }

            val ctx = ConfigParsingContext()
            val parsed = clientsParser.parse(ctx, propertiesList, templatesConfig.templates, rootUri)
            val clients = clientsValidator.validate(
                ctx, parsed,
                audiencesConfig.audiences.associateBy { it.id },
                scopesConfig.enabledScopes.associateBy(EnabledScope::scope),
                flowsConfig.flows.associateBy(AuthorizationFlow::id),
                receiversConfig.receivers.associateBy(Receiver::id),
                templatesConfig.templates[DEFAULT]?.authorizationFlow
            )
            val config = if (ctx.hasErrors) DisabledClientsConfig(ctx.errors)
            else EnabledClientsConfig(clients)
            emit(config)
        }
    }
}
