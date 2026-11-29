package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.PasswordRuleResource
import com.sympauthy.business.password.model.PasswordRule
import com.sympauthy.platform.util.wireName
import jakarta.inject.Singleton

/**
 * Publishes the rules a password the end-user chooses is held to, on each step where one is chosen.
 */
@Singleton
class PasswordRuleResourceMapper {

    fun toResources(rules: List<PasswordRule>): List<PasswordRuleResource> = rules.map(::toResource)

    private fun toResource(rule: PasswordRule) = PasswordRuleResource(
        code = rule.code,
        type = rule.type.wireName,
        value = rule.value
    )
}
