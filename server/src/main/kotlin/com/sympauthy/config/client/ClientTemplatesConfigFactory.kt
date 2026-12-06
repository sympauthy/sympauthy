package com.sympauthy.config.client

import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.flow.AuthorizationFlowsConfig
import com.sympauthy.config.flow.EnabledAuthorizationFlowsConfig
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
    @Inject private val uncheckedUrlsConfig: UrlsConfig
) {

    @Singleton
    fun provideClientTemplates(
        templatesList: List<ClientTemplateConfigurationProperties>
    ): Flow<ClientTemplatesConfig> {
        return flow {
            val scopesConfig = uncheckedScopesConfig.orNull()
            val flowsConfig = uncheckedFlowsConfig as? EnabledAuthorizationFlowsConfig
            val rootUri = uncheckedUrlsConfig.getOrNull()?.root
            if (scopesConfig == null || flowsConfig == null || rootUri == null) {
                emit(DisabledClientTemplatesConfig(emptyList()))
                return@flow
            }

            val ctx = ConfigParsingContext()
            val parsed = clientTemplatesParser.parse(ctx, templatesList, rootUri)
            val templates = clientTemplatesValidator.validate(
                ctx, parsed,
                scopesConfig.enabledScopes.associateBy(EnabledScope::scope),
                flowsConfig.flows.associateBy(AuthorizationFlow::id)
            )
            val config = if (ctx.hasErrors) DisabledClientTemplatesConfig(ctx.errors)
            else EnabledClientTemplatesConfig(templates)
            emit(config)
        }
    }
}
