package com.sympauthy.config.claim

import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.validatePositiveDuration
import com.sympauthy.expression.ClaimAclExpressionTerms
import com.sympauthy.expression.ClaimAclExpressions
import com.sympauthy.expression.exception.InvalidRuleExpressionException
import jakarta.inject.Singleton
import java.time.Duration

/**
 * Validates the expression each door of a parsed ACL is opened by, and builds final ACL models.
 *
 * An expression is refused as `docs/standards/expression-standard.md` refuses one, naming the key
 * it was written under, and the functions each door offers are [ClaimAclExpressions]'s. What an
 * accepted expression names is held to the configuration beside it, as `docs/design/claims.md`
 * states.
 */
@Singleton
class ClaimAclValidator {

    /**
     * Validate a template ACL, under the template's own keys, and build the doors it opens.
     *
     * A claim taking the template inherits them as built here rather than validating the template's text
     * again under its own key, so a template expression that cannot mean anything is reported once, where it
     * was written.
     */
    fun validateTemplateAcl(
        ctx: ConfigParsingContext,
        parsed: ParsedClaimAcl,
        configKeyPrefix: String,
        scopesById: Map<String, Scope>
    ): ClaimAcl = validateAcl(ctx, parsed, configKeyPrefix, scopesById)

    /**
     * Validate a full claim ACL and build the final [ClaimAcl]: each door the claim wrote, validated under
     * the claim's key, and the template's for each door it wrote nothing for.
     *
     * A door written as the literal `"false"` is built shut, as one nothing opens is, so the kind
     * of the claim reads the two alike.
     */
    fun validateAcl(
        ctx: ConfigParsingContext,
        parsed: ParsedClaimAcl,
        configKeyPrefix: String,
        scopesById: Map<String, Scope>
    ): ClaimAcl {
        fun door(
            written: String?,
            inherited: ClaimAclExpression?,
            key: String,
            read: (String) -> ClaimAclExpressionTerms = ClaimAclExpressions::validateTokenExpression
        ) = if (written == null) {
            inherited
        } else {
            validateDoor(ctx, written, "$configKeyPrefix.acl.$key", scopesById, read)
        }
        val template = parsed.template
        return ClaimAcl(
            collectedInFlow = door(
                parsed.collectedInFlow,
                template.collectedInFlow,
                COLLECTED_IN_FLOW_KEY,
                ClaimAclExpressions::validateFlowExpression
            ),
            readableByPerson = door(parsed.readableByPerson, template.readableByPerson, READABLE_BY_PERSON_KEY),
            writableByPerson = door(parsed.writableByPerson, template.writableByPerson, WRITABLE_BY_PERSON_KEY),
            readableByClient = door(parsed.readableByClient, template.readableByClient, READABLE_BY_CLIENT_KEY),
            writableByClient = door(parsed.writableByClient, template.writableByClient, WRITABLE_BY_CLIENT_KEY)
        )
    }

    private fun validateDoor(
        ctx: ConfigParsingContext,
        expression: String,
        configKey: String,
        scopesById: Map<String, Scope>,
        read: (String) -> ClaimAclExpressionTerms
    ): ClaimAclExpression? {
        val terms = try {
            read(expression)
        } catch (e: InvalidRuleExpressionException) {
            ctx.addError(configExceptionOf(configKey, e.configMessageId, "message" to e.reason))
            return null
        }
        if (expression.trim().equals("false", ignoreCase = true)) return null

        terms.consentedScopes.forEach { validateConsentedScope(ctx, it, configKey, scopesById) }
        terms.grantedScopes.forEach { validateGrantedScope(ctx, it, configKey, scopesById) }
        // Every age is checked before any is acted on, so a file writing two bad ones is told about both.
        val ages = terms.authenticationAges.map { validateAuthenticationAge(ctx, configKey, it) }
        if (null in ages) return null
        return ClaimAclExpression(
            expression = expression,
            consentedScopes = terms.opening.consentedScopes,
            authenticationAges = terms.opening.authenticationAges,
            asksForBoundToken = terms.opening.asksForBoundToken
        )
    }

    /**
     * Return [age], or record why no authentication can satisfy it and return null: it is not positive, or it
     * is under one second.
     *
     * A write the age refuses is challenged with it in whole seconds, so one under a second would ask the client
     * for an authentication younger than zero seconds, which is no more satisfiable than an age of zero.
     */
    private fun validateAuthenticationAge(ctx: ConfigParsingContext, configKey: String, age: Duration): Duration? {
        val positiveAge = validatePositiveDuration(ctx, configKey, age) ?: return null
        if (positiveAge >= ONE_SECOND) return positiveAge
        ctx.addError(
            configExceptionOf(
                configKey,
                "config.claim.acl.sub_second_authentication_age",
                "duration" to positiveAge.toString()
            )
        )
        return null
    }

    private fun validateConsentedScope(
        ctx: ConfigParsingContext,
        scope: String,
        configKey: String,
        scopesById: Map<String, Scope>
    ) {
        val namedScope = scopesById[scope]
        if (namedScope is ConsentableUserScope) return
        // A scope the deployment turned off is reported apart from one that was never consentable:
        // the first is fixed by enabling it or dropping the claim, the second by correcting the name.
        val detailsId = if (namedScope?.type == ScopeType.CONSENTABLE) {
            "config.claim.acl.disabled_consent_scope"
        } else {
            "config.claim.acl.not_consentable_scope"
        }
        ctx.addError(configExceptionOf(configKey, detailsId, "scope" to scope))
    }

    private fun validateGrantedScope(
        ctx: ConfigParsingContext,
        scope: String,
        configKey: String,
        scopesById: Map<String, Scope>
    ) {
        val namedScope = scopesById[scope]
        if (namedScope is GrantableUserScope || namedScope is ClientScope) return
        // Told apart as a consented scope is: a disabled one is fixed by enabling it or dropping the
        // condition, one that was never granted by correcting the name or asking for consent instead.
        val detailsId = if (namedScope?.type == ScopeType.GRANTABLE || namedScope?.type == ScopeType.CLIENT) {
            "config.claim.acl.disabled_granted_scope"
        } else {
            "config.claim.acl.not_grantable_scope"
        }
        ctx.addError(configExceptionOf(configKey, detailsId, "scope" to scope))
    }

    companion object {
        private val ONE_SECOND = Duration.ofSeconds(1)

        const val COLLECTED_IN_FLOW_KEY = "collected-in-flow"
        const val READABLE_BY_PERSON_KEY = "readable-by-person"
        const val WRITABLE_BY_PERSON_KEY = "writable-by-person"
        const val READABLE_BY_CLIENT_KEY = "readable-by-client"
        const val WRITABLE_BY_CLIENT_KEY = "writable-by-client"
    }
}
