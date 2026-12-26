package com.sympauthy.config.claim

import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.DisabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.OpenIdConnectScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.config.ConfigParsingContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration

class ClaimAclValidatorTest {

    private val validator = ClaimAclValidator()

    /**
     * The consentable scopes a deployment that disabled none of them serves, a grantable one a rule may grant,
     * and the client scope a client holds.
     */
    private val scopesById: Map<String, Scope> = OpenIdConnectScope.entries
        .associate<OpenIdConnectScope, String, Scope> { it.scope to ConsentableUserScope(scope = it.scope) } +
            mapOf(
                "premium" to GrantableUserScope(scope = "premium", publishedIn = emptySet()),
                "users:claims:read" to ClientScope(scope = "users:claims:read")
            )

    private fun parsedAcl(
        collectedInFlow: String? = null,
        readableByPerson: String? = null,
        writableByPerson: String? = null,
        readableByClient: String? = null,
        writableByClient: String? = null
    ) = ParsedClaimAcl(collectedInFlow, readableByPerson, writableByPerson, readableByClient, writableByClient)

    private fun validate(parsed: ParsedClaimAcl, ctx: ConfigParsingContext = ConfigParsingContext()): ClaimAcl =
        validator.validateAcl(ctx, parsed, "claims.test", scopesById)

    private fun errorsOf(parsed: ParsedClaimAcl, scopes: Map<String, Scope> = scopesById): List<Pair<String, String>> {
        val ctx = ConfigParsingContext()
        validator.validateAcl(ctx, parsed, "claims.test", scopes)
        return ctx.errors.map { it.key to it.messageId }
    }

    @Test
    fun `validateAcl - Build every door from the expression it was written with`() {
        val ctx = ConfigParsingContext()

        val result = validate(
            parsedAcl(
                collectedInFlow = """SCOPE_IS_CONSENTED("profile")""",
                readableByClient = """SCOPE_IS_CONSENTED("profile") || SCOPE_IS_GRANTED("users:claims:read")""",
                writableByPerson = PHONE_WRITE
            ),
            ctx
        )

        assertFalse(ctx.hasErrors)
        assertEquals(
            ClaimAcl(
                collectedInFlow = ClaimAclExpression("""SCOPE_IS_CONSENTED("profile")""", setOf("profile")),
                readableByPerson = null,
                writableByPerson = ClaimAclExpression(
                    PHONE_WRITE,
                    consentedScopes = setOf("phone"),
                    authenticationAges = setOf(Duration.ofMinutes(5)),
                    asksForBoundToken = true
                ),
                readableByClient = ClaimAclExpression(
                    """SCOPE_IS_CONSENTED("profile") || SCOPE_IS_GRANTED("users:claims:read")""",
                    consentedScopes = setOf("profile")
                ),
                writableByClient = null
            ),
            result
        )
    }

    @Test
    fun `validateAcl - Shut a door written as the literal false`() {
        assertNull(validate(parsedAcl(writableByClient = "false")).writableByClient)
    }

    @Test
    fun `validateAcl - Refuse an expression that does not parse, naming its key`() {
        assertEquals(
            listOf("claims.test.acl.readable-by-client" to "config.expression.invalid"),
            errorsOf(parsedAcl(readableByClient = """SCOPE_IS_CONSENTED("profile" ||"""))
        )
    }

    @Test
    fun `validateAcl - Refuse an expression that is not a boolean`() {
        assertEquals(
            listOf("claims.test.acl.readable-by-person" to "config.expression.invalid_return"),
            errorsOf(parsedAcl(readableByPerson = """CLIENT("id")"""))
        )
    }

    @Test
    fun `validateAcl - Refuse a function of the token on the flow's door, and accept it on a token's`() {
        assertEquals(
            listOf("claims.test.acl.collected-in-flow" to "config.expression.invalid"),
            errorsOf(parsedAcl(collectedInFlow = "TOKEN_IS_BOUND()", writableByPerson = "TOKEN_IS_BOUND()"))
        )
    }

    @Test
    fun `validateAcl - Refuse a consented scope that is not consentable`() {
        assertEquals(
            listOf("claims.test.acl.readable-by-person" to "config.claim.acl.not_consentable_scope"),
            errorsOf(parsedAcl(readableByPerson = """SCOPE_IS_CONSENTED("admin:users:read")"""))
        )
    }

    @Test
    fun `validateAcl - Refuse a consented scope the deployment turned off`() {
        val scopes = scopesById + ("profile" to DisabledScope(scope = "profile", type = ScopeType.CONSENTABLE))

        assertEquals(
            listOf("claims.test.acl.readable-by-person" to "config.claim.acl.disabled_consent_scope"),
            errorsOf(parsedAcl(readableByPerson = """SCOPE_IS_CONSENTED("profile")"""), scopes)
        )
    }

    @Test
    fun `validateAcl - Refuse a granted scope no rule grants`() {
        assertEquals(
            listOf("claims.test.acl.readable-by-client" to "config.claim.acl.not_grantable_scope"),
            errorsOf(parsedAcl(readableByClient = """SCOPE_IS_GRANTED("profile")"""))
        )
    }

    @Test
    fun `validateAcl - Accept a grantable scope and a client scope as granted`() {
        assertEquals(
            emptyList<Pair<String, String>>(),
            errorsOf(
                parsedAcl(
                    writableByPerson = """SCOPE_IS_GRANTED("premium")""",
                    readableByClient = """SCOPE_IS_GRANTED("users:claims:read")"""
                )
            )
        )
    }

    @Test
    fun `validateAcl - Refuse an authentication age that is not positive as a lifetime, and build no door`() {
        val ctx = ConfigParsingContext()

        val result = validate(parsedAcl(writableByPerson = """AUTHENTICATION_IS_YOUNGER_THAN("0s")"""), ctx)

        assertNull(result.writableByPerson)
        assertEquals(
            listOf("claims.test.acl.writable-by-person" to "config.duration.not_positive"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validateAcl - Refuse every authentication age that is not positive, on whichever door names it`() {
        val zeroAge = """AUTHENTICATION_IS_YOUNGER_THAN("0s")"""
        assertEquals(
            listOf(
                "claims.test.acl.writable-by-person" to "config.duration.not_positive",
                "claims.test.acl.writable-by-person" to "config.duration.not_positive",
                "claims.test.acl.readable-by-client" to "config.duration.not_positive"
            ),
            errorsOf(
                parsedAcl(
                    writableByPerson = """$zeroAge || AUTHENTICATION_IS_YOUNGER_THAN("-1m")""",
                    readableByClient = zeroAge
                )
            )
        )
    }

    @Test
    fun `validateAcl - Refuse an authentication age under one second, and build no door`() {
        val ctx = ConfigParsingContext()

        val result = validate(parsedAcl(writableByPerson = """AUTHENTICATION_IS_YOUNGER_THAN("500ms")"""), ctx)

        assertNull(result.writableByPerson)
        assertEquals(
            listOf("claims.test.acl.writable-by-person" to "config.claim.acl.sub_second_authentication_age"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validateAcl - Accept an authentication age under one second where no refusal is challenged with it`() {
        val subSecondAge = """AUTHENTICATION_IS_YOUNGER_THAN("500ms")"""
        assertEquals(
            emptyList<Pair<String, String>>(),
            errorsOf(
                parsedAcl(
                    readableByPerson = subSecondAge,
                    writableByPerson = """$subSecondAge = false || SCOPE_IS_CONSENTED("profile")""",
                    readableByClient = subSecondAge,
                    writableByClient = subSecondAge
                )
            )
        )
    }

    @Test
    fun `validateTemplateAcl - Refuse an authentication age under one second under the template's key`() {
        val ctx = ConfigParsingContext()

        validator.validateTemplateAcl(
            ctx,
            parsedAcl(writableByPerson = """AUTHENTICATION_IS_YOUNGER_THAN("500ms")"""),
            "templates.claims.test",
            scopesById
        )

        assertEquals(
            listOf("templates.claims.test.acl.writable-by-person" to "config.claim.acl.sub_second_authentication_age"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validateAcl - Accept an authentication age of one second`() {
        val ctx = ConfigParsingContext()

        val result = validate(parsedAcl(writableByPerson = """AUTHENTICATION_IS_YOUNGER_THAN("1s")"""), ctx)

        assertEquals(setOf(Duration.ofSeconds(1)), result.writableByPerson?.authenticationAges)
        assertEquals(emptyList<Any>(), ctx.errors)
    }

    @Test
    fun `validateAcl - Refuse an authentication age that is not a duration`() {
        assertEquals(
            listOf("claims.test.acl.writable-by-person" to "config.expression.invalid"),
            errorsOf(parsedAcl(writableByPerson = """AUTHENTICATION_IS_YOUNGER_THAN("soon")"""))
        )
    }

    @Test
    fun `validateTemplateAcl - Build the template's doors and refuse one under the template's key`() {
        val ctx = ConfigParsingContext()

        val result = validator.validateTemplateAcl(
            ctx,
            parsedAcl(
                readableByClient = """SCOPE_IS_GRANTED("users:claims:read")""",
                writableByClient = "TOKEN_IS_BOUND("
            ),
            "templates.claims.test",
            scopesById
        )

        assertEquals(
            ClaimAcl.SHUT.copy(readableByClient = ClaimAclExpression("""SCOPE_IS_GRANTED("users:claims:read")""")),
            result
        )
        assertEquals(
            listOf("templates.claims.test.acl.writable-by-client" to "config.expression.invalid"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validateAcl - Inherit a template's door without validating it again under the claim's key`() {
        val ctx = ConfigParsingContext()
        // Validated once under the template's key; a scope no deployment declares would be refused again here
        // were the claim reading the template's text rather than its result.
        val inherited =
            ClaimAclExpression("""SCOPE_IS_CONSENTED("undeclared")""", consentedScopes = setOf("undeclared"))

        val result = validate(parsedAcl().copy(template = ClaimAcl.SHUT.copy(readableByClient = inherited)), ctx)

        assertFalse(ctx.hasErrors)
        assertEquals(inherited, result.readableByClient)
    }

    @Test
    fun `validateAcl - Shut a door the template opens where the claim writes the literal false`() {
        val template = ClaimAcl.SHUT.copy(writableByClient = ClaimAclExpression("true"))

        assertNull(validate(parsedAcl(writableByClient = "false").copy(template = template)).writableByClient)
    }

    @Test
    fun `validateAcl - Hold only the conditions that can open the door`() {
        val result = validate(
            parsedAcl(
                readableByClient = """SCOPE_IS_CONSENTED("profile") && !SCOPE_IS_CONSENTED("email") && """ +
                        """!TOKEN_IS_BOUND()"""
            )
        )

        assertEquals(setOf("profile"), result.readableByClient?.consentedScopes)
        assertEquals(false, result.readableByClient?.asksForBoundToken)
    }

    @Test
    fun `validateAcl - Refuse a granted scope the deployment turned off`() {
        val scopes = scopesById + ("premium" to DisabledScope(scope = "premium", type = ScopeType.GRANTABLE))

        assertEquals(
            listOf("claims.test.acl.writable-by-person" to "config.claim.acl.disabled_granted_scope"),
            errorsOf(parsedAcl(writableByPerson = """SCOPE_IS_GRANTED("premium")"""), scopes)
        )
    }

    private companion object {
        const val PHONE_WRITE =
            """SCOPE_IS_CONSENTED("phone") && TOKEN_IS_BOUND() && AUTHENTICATION_IS_YOUNGER_THAN("5m")"""
    }
}
