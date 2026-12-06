package com.sympauthy.config.claim

import com.sympauthy.business.scope.model.Scope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.scope.ScopesConfig
import com.sympauthy.config.scope.orNull
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class ClaimTemplatesConfigFactory(
    @Inject private val claimTemplatesParser: ClaimTemplatesConfigParser,
    @Inject private val claimTemplatesValidator: ClaimTemplatesConfigValidator,
    @Inject private val uncheckedScopesConfig: ScopesConfig
) {

    @Singleton
    fun provideClaimTemplates(
        templatesList: List<ClaimTemplateConfigurationProperties>
    ): ClaimTemplatesConfig {
        val enabledScopesConfig = uncheckedScopesConfig.orNull()
            ?: return DisabledClaimTemplatesConfig(emptyList())

        val ctx = ConfigParsingContext()
        val parsed = claimTemplatesParser.parse(ctx, templatesList)
        val templates = claimTemplatesValidator.validate(
            ctx, parsed,
            enabledScopesConfig.scopes.associateBy(Scope::scope)
        )
        return if (ctx.hasErrors) DisabledClaimTemplatesConfig(ctx.errors)
        else EnabledClaimTemplatesConfig(templates)
    }
}
