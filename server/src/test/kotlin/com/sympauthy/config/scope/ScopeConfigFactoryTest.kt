package com.sympauthy.config.scope

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.scope.AdminScope
import com.sympauthy.business.scope.BuiltInClientScope
import com.sympauthy.business.scope.BuiltInGrantableScope
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.DisabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.OpenIdConnectScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopePublicationPlace
import com.sympauthy.business.scope.ScopePublicationPlace.DISCOVERY
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.admin.AdminConfig
import com.sympauthy.config.admin.DisabledAdminConfig
import com.sympauthy.config.admin.EnabledAdminConfig
import com.sympauthy.config.audience.EnabledAudiencesConfig
import com.sympauthy.config.exception.ConfigurationException
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ScopeConfigFactoryTest {

    @SpyK
    var parser = ConfigParser()

    lateinit var factory: ScopeConfigFactory

    @BeforeEach
    fun setUp() {
        factory = factoryWith()
    }

    private fun factoryWith(
        templates: List<ScopeTemplate> = emptyList(),
        audiences: List<String> = emptyList(),
        adminConfig: AdminConfig = DisabledAdminConfig(emptyList())
    ): ScopeConfigFactory {
        return ScopeConfigFactory(
            ScopeConfigParser(parser),
            ScopeConfigValidator(),
            EnabledScopeTemplatesConfig(templates.associateBy { it.id }),
            EnabledAudiencesConfig(audiences.map { Audience(
                id = it,
                tokenAudience = it,
                firstPartyConsent = FirstPartyConsent.AUTOMATIC
            ) }),
            adminConfig
        )
    }

    private fun scopeProperties(
        id: String,
        type: String? = null,
        template: String? = null,
        enabled: String? = null,
        publishedIn: List<String>? = null,
        audience: String? = null
    ): ScopeConfigurationProperties {
        return ScopeConfigurationProperties(id).apply {
            this.type = type
            this.template = template
            this.enabled = enabled
            this.publishedIn = publishedIn
            this.audience = audience
        }
    }

    private fun scopeTemplate(
        id: String,
        enabled: Boolean? = null,
        publishedIn: Set<ScopePublicationPlace>? = null,
        type: String? = null,
        audienceId: String? = null
    ) = ScopeTemplate(
        id = id,
        enabled = enabled,
        publishedIn = publishedIn,
        type = type,
        audienceId = audienceId
    )

    private fun ScopesConfig.scopeNamed(id: String): Scope? {
        return (this as EnabledScopesConfig).scopes.firstOrNull { it.scope == id }
    }

    private fun ScopesConfig.onlyError(): ConfigurationException {
        val errors = errors()
        assertEquals(1, errors.size)
        return errors.first()
    }

    /** Every configuration error, as the key it was reported at mapped to the code reported there. */
    private fun ScopesConfig.errorsByKey(): Map<String, String> {
        return errors().associate { it.key to it.messageId }
    }

    private fun ScopesConfig.errors(): List<ConfigurationException> {
        assertInstanceOf(DisabledScopesConfig::class.java, this)
        return (this as DisabledScopesConfig).configurationErrors!!.map { it as ConfigurationException }
    }

    @Test
    fun `provideScopes - Take an OpenID Connect scope off from the template it names`() {
        val factory = factoryWith(
            templates = listOf(scopeTemplate(id = "my-template", enabled = false))
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "profile", template = "my-template")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val scope = assertInstanceOf(DisabledScope::class.java, result.scopeNamed("profile"))
        assertEquals(ScopeType.CONSENTABLE, scope.type)
    }

    @Test
    fun `provideScopes - Take an OpenID Connect scope off from its own entry`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "profile", enabled = "false")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(DisabledScope::class.java, result.scopeNamed("profile"))
    }

    @Test
    fun `provideScopes - Let an OpenID Connect scope property override its template`() {
        val factory = factoryWith(
            templates = listOf(scopeTemplate(id = "my-template", enabled = false))
        )

        val result = factory.provideScopes(
            listOf(scopeProperties(id = "email", template = "my-template", enabled = "true"))
        )

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("email"))
    }

    @Test
    fun `provideScopes - Enable an OpenID Connect scope when no template applies`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "profile")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("profile"))
    }

    @Test
    fun `provideScopes - Serve every OpenID Connect scope the deployment did not disable`() {
        val result = factory.provideScopes(emptyList())

        OpenIdConnectScope.entries.forEach {
            assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed(it.scope))
        }
    }


    @Test
    fun `provideScopes - Advertise a custom scope the deployment said nothing about`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val scope = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-scope"))
        assertEquals(setOf(DISCOVERY), scope.publishedIn)
    }

    @Test
    fun `provideScopes - Keep a custom scope out of the discovery document`() {
        val result = factory.provideScopes(
            listOf(
                scopeProperties(id = "my-grantable", publishedIn = emptyList()),
                scopeProperties(id = "my-consentable", type = "consentable", publishedIn = emptyList())
            )
        )

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val grantable = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-grantable"))
        val consentable = assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("my-consentable"))
        assertEquals(emptySet<ScopePublicationPlace>(), grantable.publishedIn)
        assertEquals(emptySet<ScopePublicationPlace>(), consentable.publishedIn)
    }

    @Test
    fun `provideScopes - Take where a custom scope is published from the template it names`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "my-template", publishedIn = emptySet())
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", template = "my-template")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val scope = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-scope"))
        assertEquals(emptySet<ScopePublicationPlace>(), scope.publishedIn)
    }

    @Test
    fun `provideScopes - Let a custom scope property override where its template publishes it`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "my-template", publishedIn = emptySet())
            )
        )

        val result = factory.provideScopes(
            listOf(scopeProperties(id = "my-scope", template = "my-template", publishedIn = listOf("discovery")))
        )

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val scope = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-scope"))
        assertEquals(setOf(DISCOVERY), scope.publishedIn)
    }

    @Test
    fun `provideScopes - Keep an OpenID Connect scope out of the discovery document`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "profile", publishedIn = emptyList())))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val profile = assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("profile"))
        val email = assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("email"))
        assertEquals(emptySet<ScopePublicationPlace>(), profile.publishedIn)
        assertEquals(setOf(DISCOVERY), email.publishedIn)
    }

    @Test
    fun `provideScopes - Report a place that names nothing`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", publishedIn = listOf("nowhere"))))

        assertEquals(mapOf("scopes.my-scope.published-in[0]" to "config.invalid_enum_value"), result.errorsByKey())
    }

    @Test
    fun `provideScopes - Apply default_custom template type to a custom scope`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "default_custom", type = "consentable")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("my-scope"))
    }

    @Test
    fun `provideScopes - Let a custom scope property override its template type`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "default_custom", type = "consentable")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", type = "grantable")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-scope"))
    }

    @Test
    fun `provideScopes - Default a custom scope to grantable when no template applies`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed("my-scope"))
    }

    @Test
    fun `provideScopes - Use the template a custom scope names`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "default_custom", type = "grantable"),
                scopeTemplate(id = "my-template", type = "consentable")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", template = "my-template")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(ConsentableUserScope::class.java, result.scopeNamed("my-scope"))
    }

    @Test
    fun `provideScopes - Take a custom scope off from its own entry`() {
        val factory = factoryWith(audiences = listOf("partners"))

        val result = factory.provideScopes(
            listOf(
                scopeProperties(id = "my-scope", type = "consentable", enabled = "false", audience = "partners")
            )
        )

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        val scope = assertInstanceOf(DisabledScope::class.java, result.scopeNamed("my-scope"))
        assertEquals(ScopeType.CONSENTABLE, scope.type)
        assertEquals("partners", scope.audienceId)
    }

    @Test
    fun `provideScopes - Take a custom scope off from the template it names`() {
        val factory = factoryWith(
            templates = listOf(scopeTemplate(id = "my-template", enabled = false))
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", template = "my-template")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertInstanceOf(DisabledScope::class.java, result.scopeNamed("my-scope"))
    }

    @Test
    fun `provideScopes - Report what is wrong with a custom scope the deployment turned off`() {
        val result = factory.provideScopes(
            listOf(scopeProperties(id = "my-scope", enabled = "false", audience = "nonexistent"))
        )

        val error = result.onlyError()
        assertEquals("scopes.my-scope.audience", error.key)
        assertEquals("config.scope.audience.not_found", error.messageId)
    }

    @Test
    fun `provideScopes - Serve the built-in grantable and client scopes`() {
        val result = factory.provideScopes(emptyList())

        BuiltInGrantableScope.entries.forEach {
            val scope = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed(it.scope))
            assertEquals(it.publishedIn, scope.publishedIn)
        }
        BuiltInClientScope.entries.forEach {
            assertInstanceOf(ClientScope::class.java, result.scopeNamed(it.scope))
        }
    }

    @Test
    fun `provideScopes - Bind the admin scopes to the configured admin audience`() {
        val factory = factoryWith(
            adminConfig = EnabledAdminConfig(enabled = true, integratedUi = true, audienceId = "admin")
        )

        val result = factory.provideScopes(emptyList())

        AdminScope.entries.forEach { adminScope ->
            val scope = assertInstanceOf(GrantableUserScope::class.java, result.scopeNamed(adminScope.scope))
            assertEquals(emptySet<ScopePublicationPlace>(), scope.publishedIn)
            assertEquals("admin", scope.audienceId)
        }
    }

    @Test
    fun `provideScopes - Serve no admin scope when the administration API is not configured`() {
        val result = factory.provideScopes(emptyList())

        AdminScope.entries.forEach {
            assertNull(result.scopeNamed(it.scope))
        }
    }

    @Test
    fun `provideScopes - Reject a scope the server defines itself`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = BuiltInGrantableScope.OPENID.scope)))

        assertInstanceOf(DisabledScopesConfig::class.java, result)
        val error = (result as DisabledScopesConfig).configurationErrors!!.first()
        assertTrue(error.message!!.contains("config.scope.builtin_not_configurable"))
    }

    @Test
    fun `provideScopes - Bind a custom scope to the audience it names`() {
        val factory = factoryWith(audiences = listOf("partners"))

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", audience = "partners")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertEquals("partners", result.scopeNamed("my-scope")!!.audienceId)
    }

    @Test
    fun `provideScopes - Bind a custom scope to the audience its template names`() {
        val factory = factoryWith(
            audiences = listOf("partners"),
            templates = listOf(
                scopeTemplate(id = "default_custom", audienceId = "partners")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope")))

        assertInstanceOf(EnabledScopesConfig::class.java, result)
        assertEquals("partners", result.scopeNamed("my-scope")!!.audienceId)
    }

    @Test
    fun `provideScopes - Report an audience a custom scope inherits from a template at that template`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "default_custom", audienceId = "nonexistent")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope")))

        val error = result.onlyError()
        assertEquals("templates.scopes.default_custom.audience", error.key)
        assertEquals("config.scope.audience.not_found", error.messageId)
    }

    @Test
    fun `provideScopes - Refuse an audience named on an OpenID Connect scope`() {
        val factory = factoryWith(audiences = listOf("partners"))

        val result = factory.provideScopes(listOf(scopeProperties(id = "email", audience = "partners")))

        val error = result.onlyError()
        assertEquals("scopes.email.audience", error.key)
        assertEquals("config.scope.audience.not_allowed_for_openid", error.messageId)
    }

    @Test
    fun `provideScopes - Refuse an audience an OpenID Connect scope inherits from the template it names`() {
        val factory = factoryWith(
            audiences = listOf("partners"),
            templates = listOf(
                scopeTemplate(id = "my-template", audienceId = "partners")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "email", template = "my-template")))

        val error = result.onlyError()
        assertEquals("scopes.email.template", error.key)
        assertEquals("config.scope.template.audience_not_allowed_for_openid", error.messageId)
    }

    @Test
    fun `provideScopes - Refuse a type named on an OpenID Connect scope`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "email", type = "grantable")))

        val error = result.onlyError()
        assertEquals("scopes.email.type", error.key)
        assertEquals("config.scope.type.not_allowed_for_openid", error.messageId)
    }

    @Test
    fun `provideScopes - Refuse a type an OpenID Connect scope inherits from the template it names`() {
        val factory = factoryWith(
            templates = listOf(
                scopeTemplate(id = "my-template", type = "grantable")
            )
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "email", template = "my-template")))

        val error = result.onlyError()
        assertEquals("scopes.email.template", error.key)
        assertEquals("config.scope.template.type_not_allowed_for_openid", error.messageId)
    }

    @Test
    fun `provideScopes - Report every setting an OpenID Connect scope may not carry`() {
        val factory = factoryWith(audiences = listOf("partners"))

        val result = factory.provideScopes(
            listOf(scopeProperties(id = "email", type = "grantable", audience = "partners"))
        )

        assertEquals(
            mapOf(
                "scopes.email.audience" to "config.scope.audience.not_allowed_for_openid",
                "scopes.email.type" to "config.scope.type.not_allowed_for_openid"
            ),
            result.errorsByKey()
        )
    }

    @Test
    fun `provideScopes - Reject a scope referencing a default template by name`() {
        val factory = factoryWith(
            templates = listOf(scopeTemplate(id = "default_openid"))
        )

        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", template = "default_openid")))

        assertInstanceOf(DisabledScopesConfig::class.java, result)
        val error = (result as DisabledScopesConfig).configurationErrors!!.first()
        assertTrue(error.message!!.contains("config.scope.template.cannot_reference_default"))
    }

    @Test
    fun `provideScopes - Reject a scope referencing a template that does not exist`() {
        val result = factory.provideScopes(listOf(scopeProperties(id = "my-scope", template = "nonexistent")))

        assertInstanceOf(DisabledScopesConfig::class.java, result)
        val error = (result as DisabledScopesConfig).configurationErrors!!.first()
        assertTrue(error.message!!.contains("config.scope.template.not_found"))
    }
}
