package com.sympauthy.business.actas

import com.sympauthy.business.actas.ActAsRuleBehavior.ALLOW
import com.sympauthy.business.actas.ActAsRuleBehavior.DENY
import com.sympauthy.business.client.Client
import com.sympauthy.config.actas.EnabledActAsRulesConfig
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(MockKExtension::class)
class ActAsRuleManagerTest {

    private val client = mockk<Client>(relaxed = true)

    private fun manager(vararg rules: ActAsRule) = ActAsRuleManager(
        actAsRuleExpressionExecutor = ActAsRuleExpressionExecutor(),
        uncheckedActAsRulesConfigFlow = flowOf(EnabledActAsRulesConfig(rules.toList()))
    )

    private fun rule(behavior: ActAsRuleBehavior, order: Int, vararg expressions: String) = ActAsRule(
        userDefinedName = null,
        behavior = behavior,
        order = order,
        expressions = expressions.toList()
    )

    @Test
    fun `isActAsAllowed - Fail closed without a rule`() = runTest {
        assertFalse(manager().isActAsAllowed(client, emptyList()))
    }

    @Test
    fun `isActAsAllowed - Fail closed when no rule matches`() = runTest {
        assertFalse(manager(rule(ALLOW, 0, "false")).isActAsAllowed(client, emptyList()))
    }

    @Test
    fun `isActAsAllowed - Allow on a matching allow rule`() = runTest {
        assertTrue(manager(rule(ALLOW, 0, "true")).isActAsAllowed(client, emptyList()))
    }

    @Test
    fun `isActAsAllowed - Deny on a matching deny rule`() = runTest {
        assertFalse(manager(rule(DENY, 0, "true")).isActAsAllowed(client, emptyList()))
    }

    @Test
    fun `isActAsAllowed - Let a deny win over an allow at the same order`() = runTest {
        assertFalse(
            manager(
                rule(ALLOW, 0, "true"),
                rule(DENY, 0, "true")
            ).isActAsAllowed(client, emptyList())
        )
    }

    @Test
    fun `isActAsAllowed - Let a higher order allow win over a lower order deny`() = runTest {
        assertTrue(
            manager(
                rule(ALLOW, 1, "true"),
                rule(DENY, 0, "true")
            ).isActAsAllowed(client, emptyList())
        )
    }

    @Test
    fun `isActAsAllowed - Require every expression of a rule to match`() = runTest {
        assertFalse(manager(rule(ALLOW, 0, "true", "false")).isActAsAllowed(client, emptyList()))
    }
}
