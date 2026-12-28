package com.sympauthy.config.auth

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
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
    fun `parse - Require a minimum length, whether password sign-in is on or off`() {
        listOf("true", "false").forEach { enabled ->
            val ctx = ConfigParsingContext()

            parse(ctx, byPasswordEnabled = enabled, minLength = null)

            assertEquals(
                listOf("auth.by-password.min-length" to "config.missing"),
                ctx.errors.map { it.key to it.messageId },
                "enabled = $enabled"
            )
        }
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

    @Test
    fun `parse - Read the issuer as written, and as a URL`() {
        val ctx = ConfigParsingContext()

        val parsed = parse(ctx, issuer = "http://localhost:8080")

        assertEquals("http://localhost:8080", parsed.issuer)
        assertEquals("http", parsed.issuerUri?.scheme)
        assertEquals("localhost", parsed.issuerUri?.host)
        assertEquals(emptyList<Pair<String, String>>(), ctx.errors.map { it.key to it.messageId })
    }

    @Test
    fun `parse - Refuse an issuer that is no http or https URL naming a host`() {
        listOf("sympauthy", "ftp://auth.example.com", "https:///realms").forEach { issuer ->
            val ctx = ConfigParsingContext()

            assertNull(parse(ctx, issuer = issuer).issuerUri)
            assertEquals(
                listOf("auth.issuer" to "config.invalid_url"),
                ctx.errors.map { it.key to it.messageId },
                issuer
            )
        }
    }

    @Test
    fun `parse - Report a missing issuer once`() {
        val ctx = ConfigParsingContext()

        parse(ctx, issuer = null)

        assertEquals(listOf("auth.issuer" to "config.missing"), ctx.errors.map { it.key to it.messageId })
    }

    private fun parse(
        ctx: ConfigParsingContext,
        issuer: String? = "https://auth.example.com",
        byPasswordEnabled: String? = "false",
        dpopRequired: String? = "false",
        minLength: String? = "15",
        maxLength: String? = null
    ) = parser.parse(
        ctx = ctx,
        properties = object : AuthConfigurationProperties {
            override val issuer = issuer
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
