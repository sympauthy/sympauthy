package com.sympauthy.config.provider

import com.jayway.jsonpath.JsonPath
import com.sympauthy.business.provider.ProviderUserInfoPathKey
import com.sympauthy.config.ConfigParsingContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI

class ProvidersConfigValidatorTest {

    private val validator = ProvidersConfigValidator()

    @Test
    fun `validate - Accept an OAuth2 provider mapping every required identifier claim`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oauth2Provider(ProviderUserInfoPathKey.EMAIL, ProviderUserInfoPathKey.PREFERRED_USERNAME)),
            requiredIdentifierClaims = listOf("email", "preferred_username")
        )

        assertEquals(1, providers.size)
        assertTrue(ctx.errors.isEmpty())
    }

    @Test
    fun `validate - Refuse an OAuth2 provider mapping no path for a required identifier claim`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oauth2Provider(ProviderUserInfoPathKey.EMAIL)),
            requiredIdentifierClaims = listOf("email", "phone_number")
        )

        assertTrue(providers.isEmpty())
        assertEquals(
            listOf(Triple("providers.discord.user-info.paths", "config.provider.user_info.missing_identifier_claim_key",
                mapOf<String, Any>("claim" to "phone_number"))),
            ctx.errors.map { Triple(it.key, it.messageId, it.values) }
        )
    }

    @Test
    fun `validate - Refuse an OAuth2 provider mapping a path that may match several members`() {
        val ctx = ConfigParsingContext()
        val provider = oauth2Provider(ProviderUserInfoPathKey.EMAIL)
        val parsed = provider.copy(
            userInfoPaths = provider.userInfoPaths!! + (ProviderUserInfoPathKey.EMAIL to JsonPath.compile(
                "$.emails[?(@.primary)].value"
            ))
        )

        val providers = validator.validate(ctx, listOf(parsed), requiredIdentifierClaims = emptyList())

        assertTrue(providers.isEmpty())
        assertEquals(
            listOf("providers.discord.user-info.paths.email" to "config.provider.user_info.indefinite_path"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse an OAuth2 provider for an identifier claim no path can carry`() {
        val ctx = ConfigParsingContext()

        validator.validate(ctx, listOf(oauth2Provider()), requiredIdentifierClaims = listOf("employee_number"))

        assertEquals(
            listOf("config.provider.user_info.missing_identifier_claim_key"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Refuse an OpenID Connect provider not requesting the scope of a required identifier claim`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oidcProvider("openid", "profile")),
            requiredIdentifierClaims = listOf("email")
        )

        assertTrue(providers.isEmpty())
        assertEquals(
            listOf(Triple("providers.google.oidc.scopes", "config.provider.oidc.missing_identifier_claim_scope",
                mapOf<String, Any>("claim" to "email", "scope" to "email"))),
            ctx.errors.map { Triple(it.key, it.messageId, it.values) }
        )
    }

    @Test
    fun `validate - Accept an OpenID Connect provider requesting the scope of every required identifier claim`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oidcProvider("openid", "email")),
            requiredIdentifierClaims = listOf("email")
        )

        assertEquals(1, providers.size)
        assertTrue(ctx.errors.isEmpty())
    }

    @Test
    fun `validate - Accept an OpenID Connect provider for an identifier claim no standard scope returns`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oidcProvider("openid")),
            requiredIdentifierClaims = listOf("employee_number")
        )

        assertEquals(1, providers.size)
        assertTrue(ctx.errors.isEmpty())
    }

    @Test
    fun `validate - Require nothing of a provider where no identifier claim is required`() {
        val ctx = ConfigParsingContext()

        val providers = validator.validate(
            ctx,
            listOf(oauth2Provider(), oidcProvider("openid")),
            requiredIdentifierClaims = emptyList()
        )

        assertEquals(2, providers.size)
        assertTrue(ctx.errors.isEmpty())
    }

    @Test
    fun `validate - Refuse a provider named after the key health publishes its impact under`() {
        val ctx = ConfigParsingContext()

        validator.validate(ctx, listOf(oauth2Provider(id = "impact")), requiredIdentifierClaims = emptyList())

        assertEquals(
            listOf("providers.impact" to "config.health_reserved_identifier"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    private fun oauth2Provider(vararg mapped: ProviderUserInfoPathKey, id: String = "discord") = ParsedProviderConfig(
        id = id,
        name = "Discord",
        hasOidc = false,
        hasOAuth2 = true,
        oauth2ClientId = "client-id",
        oauth2ClientSecret = "client-secret",
        oauth2Scopes = listOf("email"),
        oauth2AuthorizationUri = URI.create("https://provider.example.com/authorize"),
        oauth2TokenUri = URI.create("https://provider.example.com/token"),
        oidcClientId = null,
        oidcClientSecret = null,
        oidcScopes = emptyList(),
        oidcIssuer = null,
        userInfoUri = URI.create("https://provider.example.com/me"),
        userInfoPaths = (listOf(ProviderUserInfoPathKey.SUB) + mapped)
            .associateWith { JsonPath.compile("$.${it.name.lowercase()}") },
        hasUserInfo = true
    )

    private fun oidcProvider(vararg scopes: String) = ParsedProviderConfig(
        id = "google",
        name = "Google",
        hasOidc = true,
        hasOAuth2 = false,
        oauth2ClientId = null,
        oauth2ClientSecret = null,
        oauth2Scopes = null,
        oauth2AuthorizationUri = null,
        oauth2TokenUri = null,
        oidcClientId = "client-id",
        oidcClientSecret = "client-secret",
        oidcScopes = scopes.toList(),
        oidcIssuer = URI.create("https://accounts.example.com"),
        userInfoUri = null,
        userInfoPaths = null,
        hasUserInfo = false
    )
}
