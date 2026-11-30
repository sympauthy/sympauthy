package com.sympauthy.business.password.model

import com.sympauthy.business.password.model.PasswordRuleType.INTEGER

/**
 * One rule a password a person chooses is held to, as the deployment configured it under `auth.by-password`.
 * Where the rules hold, and where they do not, is `docs/design/passwords.md`.
 *
 * **[code] is a key**: the page a person chooses a password on words the rule by it, so renaming or removing one
 * breaks that page the way renaming a wire field does. Each subtype is one [type]. See
 * `docs/design/interactive-flow.md`.
 */
sealed class PasswordRule {
    /**
     * How [value] is written.
     */
    abstract val type: PasswordRuleType

    /**
     * What this rule is, in snake_case.
     */
    abstract val code: String

    /**
     * The value the deployment configured the rule with.
     */
    abstract val value: Any

    /**
     * A password holds at least [value] Unicode code points, counted in Normalization Form C.
     */
    data class MinLength(override val value: Int) : PasswordRule() {
        override val type get() = INTEGER
        override val code get() = "min_length"
    }

    /**
     * A password holds at most [value] Unicode code points, counted in Normalization Form C.
     */
    data class MaxLength(override val value: Int) : PasswordRule() {
        override val type get() = INTEGER
        override val code get() = "max_length"
    }
}

/**
 * How the value of a [PasswordRule] is written.
 */
enum class PasswordRuleType {
    INTEGER
}
