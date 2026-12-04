package com.sympauthy.config.factory

import com.sympauthy.business.claim.model.ClaimKind
import com.sympauthy.business.claim.model.ClaimPublicationPlace.ID_TOKEN
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.StandardClaimGroup
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.model.DisabledClaimTemplatesConfig
import com.sympauthy.config.model.EnabledClaimTemplatesConfig
import com.sympauthy.config.model.EnabledScopesConfig
import com.sympauthy.config.parsing.ClaimAclParser
import com.sympauthy.config.parsing.ClaimTemplatesConfigParser
import com.sympauthy.config.properties.ClaimTemplateConfigurationProperties
import com.sympauthy.config.validation.ClaimAclValidator
import com.sympauthy.config.validation.ClaimTemplatesConfigValidator
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ClaimTemplatesConfigFactoryTest {

    @SpyK
    var parser = ConfigParser()

    lateinit var factory: ClaimTemplatesConfigFactory

    private fun setUp() {
        val claimAclParser = ClaimAclParser()
        val claimAclValidator = ClaimAclValidator()
        factory = ClaimTemplatesConfigFactory(
            ClaimTemplatesConfigParser(parser, claimAclParser),
            ClaimTemplatesConfigValidator(claimAclValidator),
            EnabledScopesConfig(emptyList())
        )
    }

    private fun templateProperties(
        id: String,
        enabled: String? = null,
        required: String? = null,
        group: String? = null,
        publishedIn: List<String>? = null,
        publishedInWhenRequested: List<String>? = null,
        kind: String? = null
    ): ClaimTemplateConfigurationProperties {
        return ClaimTemplateConfigurationProperties(id).apply {
            this.group = group
            this.publishedIn = publishedIn
            this.publishedInWhenRequested = publishedInWhenRequested
            this.kind = kind
        }.also {
            if (enabled != null) {
                val field = ClaimTemplateConfigurationProperties::class.java.getDeclaredField("enabled")
                field.isAccessible = true
                field.set(it, enabled)
            }
            if (required != null) {
                val field = ClaimTemplateConfigurationProperties::class.java.getDeclaredField("required")
                field.isAccessible = true
                field.set(it, required)
            }
        }
    }

    @Test
    fun `provideClaimTemplates - Returns enabled config with valid templates`() {
        setUp()
        val templates = listOf(
            templateProperties(id = "personal", enabled = "false"),
            templateProperties(id = "application", required = "true")
        )

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val config = result as EnabledClaimTemplatesConfig
        assertEquals(2, config.templates.size)

        val personalTemplate = config.templates["personal"]!!
        assertEquals(false, personalTemplate.enabled)
        assertNull(personalTemplate.required)

        val applicationTemplate = config.templates["application"]!!
        assertNull(applicationTemplate.enabled)
        assertEquals(true, applicationTemplate.required)
    }

    @Test
    fun `provideClaimTemplates - Returns enabled config when no templates defined`() {
        setUp()

        val result = factory.provideClaimTemplates(emptyList())

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        assertTrue((result as EnabledClaimTemplatesConfig).templates.isEmpty())
    }

    @Test
    fun `provideClaimTemplates - All fields are nullable`() {
        setUp()
        val templates = listOf(templateProperties(id = "minimal"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val template = (result as EnabledClaimTemplatesConfig).templates["minimal"]!!
        assertNull(template.enabled)
        assertNull(template.required)
        assertNull(template.group)
        assertNull(template.kind)
        assertNull(template.allowedValues)
        assertNull(template.publishedIn)
    }

    @Test
    fun `provideClaimTemplates - Parses the places it offers as a default`() {
        setUp()
        val templates = listOf(templateProperties(id = "token_only", publishedIn = listOf("id-token")))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val template = (result as EnabledClaimTemplatesConfig).templates["token_only"]!!
        assertEquals(setOf(ID_TOKEN), template.publishedIn)
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for an entry naming no place`() {
        setUp()
        val templates = listOf(templateProperties(id = "bad", publishedIn = listOf("nowhere")))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(listOf("templates.claims.bad.published-in[0]"), errors.map { it.key })
    }

    @Test
    fun `provideClaimTemplates - Parses the channels it opens to a request as a default`() {
        setUp()
        val templates = listOf(
            templateProperties(id = "askable", publishedInWhenRequested = listOf("id-token"))
        )

        val result = factory.provideClaimTemplates(templates)

        val config = assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        assertEquals(setOf(ID_TOKEN), config.templates["askable"]!!.publishedInWhenRequested)
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for a place no request can name`() {
        setUp()
        val templates = listOf(
            templateProperties(id = "bad", publishedInWhenRequested = listOf("access-token"))
        )

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(
            listOf("config.claim.template.published_in_when_requested.not_a_channel"),
            errors.map { it.messageId }
        )
        assertEquals(listOf("templates.claims.bad.published-in-when-requested"), errors.map { it.key })
        assertEquals(listOf("access-token"), errors.map { it.values["place"] })
    }

    @Test
    fun `provideClaimTemplates - Accepts a channel it names in both of its own lists`() {
        setUp()
        val templates = listOf(
            templateProperties(
                id = "overridable",
                publishedIn = listOf("id-token"),
                publishedInWhenRequested = listOf("id-token")
            )
        )

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
    }

    @Test
    fun `provideClaimTemplates - Parses a standard group`() {
        setUp()
        val templates = listOf(templateProperties(id = "with_group", group = "identity"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val template = (result as EnabledClaimTemplatesConfig).templates["with_group"]!!
        assertEquals(StandardClaimGroup.IDENTITY, template.group)
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for a blank group`() {
        setUp()
        val templates = listOf(templateProperties(id = "bad", group = ""))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(listOf("config.claim.group.blank"), errors.map { it.messageId })
        assertEquals(listOf("templates.claims.bad.group"), errors.map { it.key })
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for a group not spelled as one`() {
        setUp()
        val templates = listOf(templateProperties(id = "bad", group = "employment,details"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(listOf("config.claim.group.invalid"), errors.map { it.messageId })
        assertEquals(listOf("templates.claims.bad.group"), errors.map { it.key })
    }

    @Test
    fun `provideClaimTemplates - Parses the kind it offers as a default`() {
        setUp()
        val templates = listOf(templateProperties(id = "crm", kind = "application"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val template = (result as EnabledClaimTemplatesConfig).templates["crm"]!!
        assertEquals(ClaimKind.APPLICATION, template.kind)
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for a kind naming neither of the two`() {
        setUp()
        val templates = listOf(templateProperties(id = "bad", kind = "profile"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(listOf("templates.claims.bad.kind"), errors.map { it.key })
    }

    @Test
    fun `provideClaimTemplates - Returns disabled config for invalid boolean`() {
        setUp()
        val templates = listOf(templateProperties(id = "bad", enabled = "not_a_boolean"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
    }

    @Test
    fun `provideClaimTemplates - Parses any other group as one the configuration declares`() {
        setUp()
        val templates = listOf(templateProperties(id = "employee", group = "employment"))

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(EnabledClaimTemplatesConfig::class.java, result)
        val template = (result as EnabledClaimTemplatesConfig).templates["employee"]!!
        assertEquals(DeclaredClaimGroup("employment"), template.group)
    }

    @Test
    fun `provideClaimTemplates - Accumulates errors from multiple templates`() {
        setUp()
        val templates = listOf(
            templateProperties(id = "bad1", enabled = "invalid"),
            templateProperties(id = "bad2", required = "nope")
        )

        val result = factory.provideClaimTemplates(templates)

        assertInstanceOf(DisabledClaimTemplatesConfig::class.java, result)
        val errors = (result as DisabledClaimTemplatesConfig).configurationErrors!!
        assertEquals(2, errors.size)
    }
}
