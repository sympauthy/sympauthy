package com.sympauthy.config.scope

import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.granting.ScopeGrantingRuleBehavior
import com.sympauthy.config.ConfigParsingContext
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ScopeGrantingRulesConfigValidatorTest {

    private val validator = ScopeGrantingRulesConfigValidator()

    private val scopesById = listOf(
        GrantableUserScope("my-scope", publishedIn = emptySet()),
        GrantableUserScope(BuiltInGrantableScopeId.OPENID, publishedIn = emptySet()),
        GrantableUserScope(BuiltInGrantableScopeId.OFFLINE_ACCESS, publishedIn = emptySet())
    ).associateBy { it.scope }

    private fun rule(vararg scopeIds: String) = ParsedScopeGrantingRule(
        key = "rules.user[0]",
        userDefinedName = null,
        behavior = ScopeGrantingRuleBehavior.GRANT,
        order = null,
        scopeIds = scopeIds.toList(),
        expressions = listOf("true")
    )

    @Test
    fun `validateUserRules - Accepts a grantable scope`() = runTest {
        val ctx = ConfigParsingContext()

        val rules = validator.validateUserRules(ctx, listOf(rule("my-scope")), scopesById)

        assertTrue(ctx.errors.isEmpty())
        assertEquals(listOf("my-scope"), rules.single().scopes.map { it.scope })
    }

    @ParameterizedTest
    @ValueSource(strings = [BuiltInGrantableScopeId.OPENID, BuiltInGrantableScopeId.OFFLINE_ACCESS])
    fun `validateUserRules - Refuses an auto-granted scope, which no rule can decide`(
        autoGrantedScopeId: String
    ) = runTest {
        val ctx = ConfigParsingContext()

        val rules = validator.validateUserRules(
            ctx, listOf(rule("my-scope", autoGrantedScopeId)), scopesById
        )

        assertTrue(rules.isEmpty())
        val error = ctx.errors.single()
        assertEquals("config.rule.scope.auto_granted_not_allowed", error.messageId)
        assertEquals("rules.user[0].scopes[1]", error.key)
    }
}
