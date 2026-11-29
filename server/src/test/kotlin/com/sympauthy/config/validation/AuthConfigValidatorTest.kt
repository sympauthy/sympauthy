package com.sympauthy.config.validation

import com.sympauthy.business.claim.model.Claim
import com.sympauthy.business.claim.model.ClaimAcl
import com.sympauthy.business.claim.model.ClaimAclExpression
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimKind
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.DisabledClaim
import com.sympauthy.business.claim.model.PersonalClaim
import com.sympauthy.business.password.model.PasswordRule
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.model.EnabledClaimsConfig
import com.sympauthy.config.parsing.ParsedAuthConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration

class AuthConfigValidatorTest {

    private val validator = AuthConfigValidator()

    private fun claim(id: String, dataType: ClaimDataType, enabled: Boolean = true): Claim =
        if (enabled) {
            PersonalClaim(
                id = id,
                verifiedId = null,
                dataType = dataType,
                group = null,
                required = false,
                allowedValues = null,
                publishedIn = ClaimPublicationPlace.entries.toSet(),
                publishedInWhenRequested = emptySet(),
                acl = acl
            )
        } else {
            DisabledClaim(
                id = id,
                verifiedId = null,
                dataType = dataType,
                kind = ClaimKind.PERSONAL,
                group = null,
                required = false,
                allowedValues = null,
                acl = acl
            )
        }

    private val acl = ClaimAcl(
        collectedInFlow = ClaimAclExpression("true"),
        readableByPerson = ClaimAclExpression("true"),
        writableByPerson = null,
        readableByClient = ClaimAclExpression("true"),
        writableByClient = null
    )

    private fun parsedAuth(
        identifierClaims: List<String>,
        accessExpiration: Duration = Duration.ofMinutes(5),
        idExpiration: Duration? = Duration.ofMinutes(5),
        refreshEnabled: Boolean? = false,
        refreshExpiration: Duration? = null,
        authorizationCodeExpiration: Duration = Duration.ofMinutes(1),
        interactiveFlowExpiration: Duration = Duration.ofMinutes(30),
        grantExpiration: Duration? = null,
        byPasswordEnabled: Boolean? = true,
        byPasswordMinLength: Int? = 15,
        byPasswordMaxLength: Int? = null
    ) = ParsedAuthConfig(
        issuer = "https://auth.example.com",
        accessExpiration = accessExpiration,
        idExpiration = idExpiration,
        refreshEnabled = refreshEnabled,
        refreshExpiration = refreshExpiration,
        dpopRequired = false,
        authorizationCodeExpiration = authorizationCodeExpiration,
        interactiveFlowExpiration = interactiveFlowExpiration,
        grantExpiration = grantExpiration,
        identifierClaims = identifierClaims,
        userMergingEnabled = false,
        byPasswordEnabled = byPasswordEnabled,
        byPasswordMinLength = byPasswordMinLength,
        byPasswordMaxLength = byPasswordMaxLength
    )

    private fun validate(identifierClaims: List<String>, vararg claims: Claim): ConfigParsingContext {
        val ctx = ConfigParsingContext()
        validator.validate(ctx, parsedAuth(identifierClaims), EnabledClaimsConfig(claims.toList()), emptySet())
        return ctx
    }

    private fun validatePasswordLengths(
        enabled: Boolean? = true,
        minLength: Int? = 15,
        maxLength: Int? = null,
        ctx: ConfigParsingContext = ConfigParsingContext()
    ): Pair<ConfigParsingContext, List<PasswordRule>?> {
        val validated = validator.validate(
            ctx,
            parsedAuth(
                listOf("email"),
                byPasswordEnabled = enabled,
                byPasswordMinLength = minLength,
                byPasswordMaxLength = maxLength
            ),
            EnabledClaimsConfig(listOf(claim("email", ClaimDataType.EMAIL))),
            emptySet()
        )
        return ctx to validated?.byPassword?.passwordRules
    }

    private fun validateRefresh(
        enabled: Boolean?,
        expiration: Duration?,
        deploymentTokenKeys: Set<String>,
        ctx: ConfigParsingContext = ConfigParsingContext()
    ): Pair<ConfigParsingContext, Duration?> {
        val validated = validator.validate(
            ctx,
            parsedAuth(
                emptyList(),
                refreshEnabled = enabled,
                refreshExpiration = expiration,
                byPasswordEnabled = false
            ),
            EnabledClaimsConfig(emptyList()),
            deploymentTokenKeys
        )
        return ctx to validated?.token?.refreshExpiration
    }

    @Test
    fun `validate - Hold a password to the minimum alone where no maximum is written`() {
        val (ctx, rules) = validatePasswordLengths(minLength = 15)

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
        assertEquals(listOf(PasswordRule.MinLength(15)), rules)
    }

    @Test
    fun `validate - Hold a password to the minimum then the maximum`() {
        val (ctx, rules) = validatePasswordLengths(minLength = 15, maxLength = 128)

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
        assertEquals(listOf(PasswordRule.MinLength(15), PasswordRule.MaxLength(128)), rules)
    }

    @Test
    fun `validate - Refuse a minimum above the maximum, against the minimum`() {
        val (ctx, _) = validatePasswordLengths(minLength = 20, maxLength = 10)

        assertEquals(
            listOf("auth.by-password.min-length" to "config.auth.by_password.min_exceeds_max"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a minimum below one, whether password sign-in is on or off`() {
        listOf(true, false).forEach { enabled ->
            val (ctx, _) = validatePasswordLengths(enabled = enabled, minLength = 0)

            assertEquals(
                listOf("auth.by-password.min-length" to "config.auth.by_password.min_length.not_positive"),
                ctx.errors.map { it.key to it.messageId },
                "enabled = $enabled"
            )
        }
    }

    @Test
    fun `validate - Refuse a maximum below one, whatever the minimum holds`() {
        val (ctx, _) = validatePasswordLengths(minLength = 15, maxLength = 0)

        assertEquals(
            listOf("auth.by-password.max-length" to "config.auth.by_password.max_length.not_positive"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Accept a minimum while password sign-in is off`() {
        val (ctx, _) = validatePasswordLengths(enabled = false, minLength = 15)

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
    }

    @Test
    fun `validate - Refuse a maximum while password sign-in is off`() {
        val (ctx, _) = validatePasswordLengths(enabled = false, minLength = 15, maxLength = 128)

        assertEquals(
            listOf("auth.by-password.max-length" to "config.auth.by_password.max_length.unnecessary"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse no maximum as unnecessary where the password sign-in switch did not parse`() {
        val ctx = ConfigParsingContext()
        val unparsedSwitch = configExceptionOf("auth.by-password.enabled", "config.invalid_boolean")
        ctx.addError(unparsedSwitch)

        validatePasswordLengths(enabled = null, minLength = 15, maxLength = 128, ctx = ctx)

        assertEquals(listOf(unparsedSwitch), ctx.errors)
    }

    @Test
    fun `validate - Refuse every lifetime of zero, under the key it was written at`() {
        val ctx = ConfigParsingContext()

        val validated = validator.validate(
            ctx,
            parsedAuth(
                emptyList(),
                accessExpiration = Duration.ZERO,
                idExpiration = Duration.ZERO,
                refreshExpiration = Duration.ZERO,
                authorizationCodeExpiration = Duration.ZERO,
                interactiveFlowExpiration = Duration.ZERO,
                grantExpiration = Duration.ZERO
            ),
            EnabledClaimsConfig(emptyList()),
            emptySet()
        )

        assertNull(validated)
        assertEquals(
            listOf(
                "auth.token.access-expiration",
                "auth.token.id-expiration",
                "auth.token.refresh-expiration",
                "auth.authorization-code.expiration",
                "auth.interactive-flow.expiration",
                "auth.grant.expiration"
            ),
            ctx.errors.filter { it.messageId == "config.duration.not_positive" }.map { it.key }
        )
    }

    @Test
    fun `validate - Accept the refresh lifetime the default environment ships while refresh is off`() {
        val (ctx, _) = validateRefresh(
            enabled = false,
            expiration = Duration.ofDays(30),
            deploymentTokenKeys = emptySet()
        )

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
    }

    @Test
    fun `validate - Refuse a refresh lifetime a deployment wrote while refresh is off`() {
        val (ctx, _) = validateRefresh(
            enabled = false,
            expiration = Duration.ofDays(7),
            deploymentTokenKeys = setOf("auth.token.refresh-enabled", "auth.token.refresh-expiration")
        )

        assertEquals(
            listOf("auth.token.refresh-expiration" to "config.auth.token.refresh_expiration.unnecessary"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a refresh lifetime a deployment wrote with nothing under it while refresh is off`() {
        val (ctx, _) = validateRefresh(
            enabled = false,
            expiration = null,
            deploymentTokenKeys = setOf("auth.token.refresh-expiration")
        )

        assertEquals(
            listOf("auth.token.refresh-expiration" to "config.auth.token.refresh_expiration.unnecessary"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a refresh lifetime a deployment spelt another way while refresh is off, as it spelt it`() {
        listOf("auth.token.refreshExpiration", "auth.token.refresh_expiration").forEach { key ->
            val (ctx, _) = validateRefresh(
                enabled = false,
                expiration = Duration.ofDays(7),
                deploymentTokenKeys = setOf(key)
            )

            assertEquals(
                listOf(key to "config.auth.token.refresh_expiration.unnecessary"),
                ctx.errors.map { it.key to it.messageId }
            )
        }
    }

    @Test
    fun `validate - Accept a refresh lifetime a deployment wrote while refresh is on`() {
        val (ctx, refreshExpiration) = validateRefresh(
            enabled = true,
            expiration = Duration.ofDays(7),
            deploymentTokenKeys = setOf("auth.token.refresh-expiration")
        )

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
        assertEquals(Duration.ofDays(7), refreshExpiration)
    }

    @Test
    fun `validate - Refuse no refresh lifetime as unnecessary where the refresh switch did not parse`() {
        val ctx = ConfigParsingContext()
        val unparsedSwitch = configExceptionOf("auth.token.refresh-enabled", "config.invalid_boolean")
        ctx.addError(unparsedSwitch)

        validateRefresh(
            enabled = null,
            expiration = Duration.ofDays(7),
            deploymentTokenKeys = setOf("auth.token.refresh-expiration"),
            ctx = ctx
        )

        assertEquals(listOf(unparsedSwitch), ctx.errors)
    }

    @Test
    fun `validate - Give the id token the lifetime of the access token where none is written`() {
        val ctx = ConfigParsingContext()

        val validated = validator.validate(
            ctx,
            parsedAuth(listOf("email"), accessExpiration = Duration.ofMinutes(7), idExpiration = null),
            EnabledClaimsConfig(listOf(claim("email", ClaimDataType.EMAIL))),
            emptySet()
        )

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
        assertEquals(Duration.ofMinutes(7), validated?.token?.idExpiration)
    }

    /** The id token's lifetime defaults to the access token's, so the one key written is the one refused. */
    @Test
    fun `validate - Refuse an access lifetime of zero once, where no id lifetime is written`() {
        val ctx = ConfigParsingContext()

        validator.validate(
            ctx,
            parsedAuth(emptyList(), accessExpiration = Duration.ZERO, idExpiration = null),
            EnabledClaimsConfig(emptyList()),
            emptySet()
        )

        assertEquals(
            listOf("auth.token.access-expiration"),
            ctx.errors.filter { it.messageId == "config.duration.not_positive" }.map { it.key }
        )
    }

    @Test
    fun `validate - Accept a grant lifetime greater than zero`() {
        val ctx = ConfigParsingContext()
        val validated = validator.validate(
            ctx,
            parsedAuth(listOf("email"), grantExpiration = Duration.ofHours(1)),
            EnabledClaimsConfig(listOf(claim("email", ClaimDataType.EMAIL))),
            emptySet()
        )

        assertEquals(emptyList<String>(), ctx.errors.map { it.messageId })
        assertEquals(Duration.ofHours(1), validated?.grant?.expiration)
    }

    @Test
    fun `validate - Refuse an identifier claim the claims configuration does not enable`() {
        val ctx = validate(listOf("email"), claim("email", ClaimDataType.EMAIL, enabled = false))

        assertEquals(listOf("config.auth.identifier_claim.disabled"), ctx.errors.map { it.messageId })
    }

    @Test
    fun `validate - Refuse an identifier claim of a type that cannot identify anybody`() {
        val ctx = validate(listOf("birthdate"), claim("birthdate", ClaimDataType.DATE))

        assertEquals(
            listOf("config.auth.identifier_claim.unidentifiable_type"),
            ctx.errors.map { it.messageId }
        )
        assertEquals("date", ctx.errors.single().values["type"])
    }

    @Test
    fun `validate - Refuse an identifier claim naming a property a whole population shares`() {
        val ctx = validate(listOf("zoneinfo"), claim("zoneinfo", ClaimDataType.TIMEZONE))

        assertEquals(
            listOf("config.auth.identifier_claim.unidentifiable_type"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Accept every type somebody is known by and types to sign in`() {
        val identifying = listOf(
            "email" to ClaimDataType.EMAIL,
            "phone_number" to ClaimDataType.PHONE_NUMBER,
            "employee_number" to ClaimDataType.NUMBER,
            "preferred_username" to ClaimDataType.STRING
        )

        val ctx = validate(
            identifying.map { it.first },
            *identifying.map { (id, dataType) -> claim(id, dataType) }.toTypedArray()
        )

        assertFalse(ctx.hasErrors)
    }
}
