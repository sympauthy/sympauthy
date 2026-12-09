package com.sympauthy.config.scope

import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.granting.ScopeGrantingRuleBehavior
import com.sympauthy.config.ConfigParsingContext
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScopeGrantingRulesConfigValidatorTest {

    private val validator = ScopeGrantingRulesConfigValidator()

    private val scopesById = listOf(
        GrantableUserScope("my-scope", publishedIn = emptySet()),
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

    @Test
    fun `validateUserRules - Refuses offline_access, which no rule can decide`() = runTest {
        val ctx = ConfigParsingContext()

        val rules = validator.validateUserRules(
            ctx, listOf(rule("my-scope", BuiltInGrantableScopeId.OFFLINE_ACCESS)), scopesById
        )

        assertTrue(rules.isEmpty())
        val error = ctx.errors.single()
        assertEquals("config.rule.scope.offline_access_not_allowed", error.messageId)
        assertEquals("rules.user[0].scopes[1]", error.key)
    }
}
