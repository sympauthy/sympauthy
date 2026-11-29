package com.sympauthy.config.parsing

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.properties.AuthConfigurationProperties
import com.sympauthy.config.properties.AuthorizationCodeConfigurationProperties
import com.sympauthy.config.properties.ByPasswordConfigurationProperties
import com.sympauthy.config.properties.GrantConfigurationProperties
import com.sympauthy.config.properties.InteractiveFlowConfigurationProperties
import com.sympauthy.config.properties.TokenConfigurationProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AuthConfigParserTest {

    private val parser = AuthConfigParser(ConfigParser())

    @Test
    fun `parse - Read the password sign-in and DPoP switches a deployment wrote`() {
        val ctx = ConfigParsingContext()

        val parsed = parse(ctx, byPasswordEnabled = "true", dpopRequired = "true")

        assertEquals(true, parsed.byPasswordEnabled)
        assertEquals(true, parsed.dpopRequired)
        assertEquals(emptyList<Pair<String, String>>(), ctx.errors.map { it.key to it.messageId })
    }

    @Test
    fun `parse - Report every switch the deployment did not write, together`() {
        val ctx = ConfigParsingContext()

        val parsed = parse(ctx, byPasswordEnabled = null, dpopRequired = null)

        assertNull(parsed.byPasswordEnabled)
        assertNull(parsed.dpopRequired)
        assertEquals(
            listOf(
                "auth.token.dpop-required" to "config.missing",
                "auth.by-password.enabled" to "config.missing"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `parse - Report a password sign-in switch that is not a boolean`() {
        val ctx = ConfigParsingContext()

        assertNull(parse(ctx, byPasswordEnabled = "maybe").byPasswordEnabled)
        assertEquals(
            listOf("auth.by-password.enabled" to "config.invalid_boolean"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `parse - Read the lengths a deployment wrote`() {
        val ctx = ConfigParsingContext()

        val parsed = parse(ctx, byPasswordEnabled = "true", minLength = "15", maxLength = "128")

        assertEquals(15, parsed.byPasswordMinLength)
        assertEquals(128, parsed.byPasswordMaxLength)
        assertEquals(emptyList<Pair<String, String>>(), ctx.errors.map { it.key to it.messageId })
    }

    @Test
    fun `parse - Require a minimum length where password sign-in is enabled`() {
        val ctx = ConfigParsingContext()

        parse(ctx, byPasswordEnabled = "true", minLength = null)

        assertEquals(
            listOf("auth.by-password.min-length" to "config.missing"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `parse - Require no minimum length where password sign-in is disabled`() {
        val ctx = ConfigParsingContext()

        val parsed = parse(ctx, byPasswordEnabled = "false", minLength = null)

        assertNull(parsed.byPasswordMinLength)
        assertEquals(emptyList<Pair<String, String>>(), ctx.errors.map { it.key to it.messageId })
    }

    @Test
    fun `parse - Refuse a minimum length that is not an integer`() {
        val ctx = ConfigParsingContext()

        parse(ctx, byPasswordEnabled = "true", minLength = "ten")

        assertEquals(
            listOf("auth.by-password.min-length" to "config.invalid_int"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    private fun parse(
        ctx: ConfigParsingContext,
        byPasswordEnabled: String? = "false",
        dpopRequired: String? = "false",
        minLength: String? = "15",
        maxLength: String? = null
    ) = parser.parse(
        ctx = ctx,
        properties = object : AuthConfigurationProperties {
            override val issuer = "https://auth.example.com"
            override val identifierClaims: List<String>? = null
            override val userMergingEnabled = "false"
        },
        tokenProperties = object : TokenConfigurationProperties {
            override val accessExpiration = "1h"
            override val idExpiration: String? = null
            override val refreshEnabled = "true"
            override val refreshExpiration = "30d"
            override val dpopRequired = dpopRequired
        },
        authorizationCodeProperties = object : AuthorizationCodeConfigurationProperties {
            override val expiration = "1m"
        },
        interactiveFlowProperties = object : InteractiveFlowConfigurationProperties {
            override val expiration = "30m"
        },
        grantProperties = object : GrantConfigurationProperties {
            override val expiration: String? = null
        },
        byPasswordProperties = object : ByPasswordConfigurationProperties {
            override val enabled = byPasswordEnabled
            override val minLength = minLength
            override val maxLength = maxLength
        }
    )
}
