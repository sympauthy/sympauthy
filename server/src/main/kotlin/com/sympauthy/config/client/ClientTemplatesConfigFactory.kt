package com.sympauthy.config.client

import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.config.ConfigParsingContext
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
class ClientTemplatesConfigFactory(
    @Inject private val clientTemplatesParser: ClientTemplatesConfigParser,
    @Inject private val clientTemplatesValidator: ClientTemplatesConfigValidator,
    @Inject private val uncheckedScopesConfig: ScopesConfig,
    @Inject private val uncheckedFlowsConfig: AuthorizationFlowsConfig,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedReceiversConfig: ReceiversConfig
) {

    @Singleton
    fun provideClientTemplates(
        templatesList: List<ClientTemplateConfigurationProperties>
    ): Flow<ClientTemplatesConfig> {
        return flow {
            val scopesConfig = uncheckedScopesConfig.orNull()
            val flowsConfig = uncheckedFlowsConfig as? EnabledAuthorizationFlowsConfig
            val rootUri = uncheckedUrlsConfig.getOrNull()?.root
            val receiversConfig = uncheckedReceiversConfig as? EnabledReceiversConfig
            if (scopesConfig == null || flowsConfig == null || rootUri == null || receiversConfig == null) {
                emit(DisabledClientTemplatesConfig(emptyList()))
                return@flow
            }

            val ctx = ConfigParsingContext()
            val parsed = clientTemplatesParser.parse(ctx, templatesList, rootUri)
            val templates = clientTemplatesValidator.validate(
                ctx, parsed,
                scopesConfig.enabledScopes.associateBy(EnabledScope::scope),
                flowsConfig.flows.associateBy(AuthorizationFlow::id),
                receiversConfig.receivers.associateBy(Receiver::id)
            )
            val config = if (ctx.hasErrors) DisabledClientTemplatesConfig(ctx.errors)
            else EnabledClientTemplatesConfig(templates)
            emit(config)
        }
    }
}
