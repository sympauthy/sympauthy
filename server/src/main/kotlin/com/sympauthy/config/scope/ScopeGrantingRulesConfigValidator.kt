package com.sympauthy.config.scope

import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.granting.ScopeGrantingRule
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.expression.ScopeGrantingRuleExpressions
import com.sympauthy.expression.exception.InvalidRuleExpressionException
import jakarta.inject.Singleton

@Singleton
class ScopeGrantingRulesConfigValidator {

    suspend fun validateUserRules(
        ctx: ConfigParsingContext,
        parsed: List<ParsedScopeGrantingRule>,
        scopesById: Map<String, EnabledScope>
    ): List<ScopeGrantingRule> {
        return parsed.mapNotNull { rule ->
            validateRule(
                ctx,
                rule,
                scopesById,
                ::validateUserRuleScope,
                ScopeGrantingRuleExpressions::validateUserExpression
            )
        }
    }

    suspend fun validateClientRules(
        ctx: ConfigParsingContext,
        parsed: List<ParsedScopeGrantingRule>,
        scopesById: Map<String, EnabledScope>
    ): List<ScopeGrantingRule> {
        return parsed.mapNotNull { rule ->
            validateRule(
                ctx,
                rule,
                scopesById,
                ::validateClientRuleScope,
                ScopeGrantingRuleExpressions::validateClientExpression
            )
        }
    }

    private suspend fun validateRule(
        ctx: ConfigParsingContext,
        parsed: ParsedScopeGrantingRule,
        scopesById: Map<String, EnabledScope>,
        scopeValidator: (EnabledScope, String, Int, ConfigParsingContext) -> Unit,
        expressionValidator: (String) -> Unit
    ): ScopeGrantingRule? {
        val subCtx = ctx.child()

        // Validate scopes.
        val scopes = parsed.scopeIds?.mapIndexedNotNull { index, scopeId ->
            val scope = scopesById[scopeId]
            if (scope == null) {
                subCtx.addError(
                    configExceptionOf(
                        "${parsed.key}.scopes[$index]",
                        "config.rule.scope.invalid",
                        "scope" to scopeId
                    )
                )
            } else {
                scopeValidator(scope, "${parsed.key}.scopes", index, subCtx)
            }
            scope
        }

        // Validate expressions.
        parsed.expressions?.forEachIndexed { index, expression ->
            try {
                expressionValidator(expression)
            } catch (e: InvalidRuleExpressionException) {
                subCtx.addError(
                    configExceptionOf(
                        "${parsed.key}.expressions[$index]", e.configMessageId,
                        "message" to e.reason
                    )
                )
            }
        }

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.behavior == null || scopes == null || parsed.expressions == null) {
            return null
        }
        return ScopeGrantingRule(
            userDefinedName = parsed.userDefinedName,
            behavior = parsed.behavior,
            order = parsed.order ?: 0,
            scopes = scopes,
            expressions = parsed.expressions
        )
    }

    private fun validateUserRuleScope(scope: EnabledScope, key: String, index: Int, ctx: ConfigParsingContext) {
        when (scope) {
            is ConsentableUserScope -> ctx.addError(
                configExceptionOf("$key[$index]", "config.rule.scope.consentable_not_allowed", "scope" to scope.scope)
            )

            is ClientScope -> ctx.addError(
                configExceptionOf("$key[$index]", "config.rule.scope.client_scope_not_allowed", "scope" to scope.scope)
            )

            // Granted on the request alone, so no rule could ever decide it.
            is GrantableUserScope -> if (scope.scope == BuiltInGrantableScopeId.OFFLINE_ACCESS) {
                ctx.addError(
                    configExceptionOf(
                        "$key[$index]", "config.rule.scope.offline_access_not_allowed", "scope" to scope.scope
                    )
                )
            }
        }
    }

    private fun validateClientRuleScope(scope: EnabledScope, key: String, index: Int, ctx: ConfigParsingContext) {
        if (scope !is ClientScope) {
            ctx.addError(
                configExceptionOf("$key[$index]", "config.rule.scope.user_scope_not_allowed", "scope" to scope.scope)
            )
        }
    }
}
