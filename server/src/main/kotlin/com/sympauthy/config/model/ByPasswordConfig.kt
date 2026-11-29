package com.sympauthy.config.model

import com.sympauthy.business.password.model.PasswordRule

data class ByPasswordConfig(
    val enabled: Boolean,
    /**
     * The rules a password a person chooses is held to, in the order a password is checked against them. A
     * [PasswordRule.MinLength] is among them wherever [enabled] is true.
     */
    val passwordRules: List<PasswordRule>
)
