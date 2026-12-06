package com.sympauthy.config.actas

import com.sympauthy.config.ConfigParsingContext
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

@Factory
class ActAsRulesConfigFactory(
    @Inject private val rulesParser: ActAsRulesConfigParser,
    @Inject private val rulesValidator: ActAsRulesConfigValidator
) {

    @Singleton
    fun provideActAsRules(
        actAsPropertiesList: List<ActAsRuleConfigurationProperties>
    ): Flow<ActAsRulesConfig> {
        return flow {
            val ctx = ConfigParsingContext()

            val parsedActAsRules = rulesParser.parse(
                ctx, actAsPropertiesList, ActAsRuleConfigurationProperties.RULES_KEY
            )

            val actAsRules = rulesValidator.validateActAsRules(ctx, parsedActAsRules)

            if (ctx.hasErrors) {
                emit(DisabledActAsRulesConfig(ctx.errors))
            } else {
                emit(EnabledActAsRulesConfig(actAsRules))
            }
        }
    }
}
