package com.sympauthy.config.mfa

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.urls.EnabledUrlsConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.URI

class MfaConfigFactoryTest {

    private val factory = MfaConfigFactory(
        MfaConfigParser(ConfigParser()),
        MfaConfigValidator(),
        EnabledUrlsConfig(root = URI.create("https://auth.example.com:8443/base"))
    )

    private fun provide(
        required: String = "false",
        totp: String = "false",
        passkey: String = "false",
        rpId: String? = null
    ): MfaConfig = factory.provideMfaConfig(
        properties = object : MfaConfigurationProperties {
            override val required = required
        },
        totpProperties = object : MfaTotpConfigurationProperties {
            override val enabled = totp
        },
        passkeyProperties = object : MfaPasskeyConfigurationProperties {
            override val enabled = passkey
            override val rpId = rpId
        }
    )

    private fun errorsOf(config: MfaConfig): List<ConfigurationException> =
        assertInstanceOf(DisabledMfaConfig::class.java, config).configurationErrors!!
            .filterIsInstance<ConfigurationException>()

    @Test
    fun `provideMfaConfig - Create passkeys for the host of the deployment root where no domain is written`() {
        val config = assertInstanceOf(EnabledMfaConfig::class.java, provide(passkey = "true"))

        assertEquals("auth.example.com", config.passkey?.rpId)
    }

    @Test
    fun `provideMfaConfig - Create passkeys for the domain written, lowercased`() {
        val config = assertInstanceOf(EnabledMfaConfig::class.java, provide(passkey = "true", rpId = "Example.COM"))

        assertEquals("example.com", config.passkey?.rpId)
    }

    @Test
    fun `provideMfaConfig - Offer no passkey while passkeys are off`() {
        val config = assertInstanceOf(EnabledMfaConfig::class.java, provide(totp = "true"))

        assertNull(config.passkey)
    }

    @Test
    fun `provideMfaConfig - Require a passkey alone`() {
        val config = assertInstanceOf(EnabledMfaConfig::class.java, provide(required = "true", passkey = "true"))

        assertEquals(true, config.required)
    }

    @Test
    fun `provideMfaConfig - Refuse to require a second factor while no method is enabled`() {
        val errors = errorsOf(provide(required = "true"))

        assertEquals(listOf("mfa.required"), errors.map { it.key })
        assertEquals("config.mfa.method.missing_when_required", errors.single().messageId)
    }

    @Test
    fun `provideMfaConfig - Refuse a domain written while passkeys are off`() {
        val errors = errorsOf(provide(totp = "true", rpId = "example.com"))

        assertEquals(listOf("mfa.passkey.rp-id"), errors.map { it.key })
        assertEquals("config.mfa.passkey.rp_id.unnecessary", errors.single().messageId)
    }

    @Test
    fun `provideMfaConfig - Refuse a domain that is not a host name`() {
        listOf("https://example.com", "example.com:443", "example.com/path", "-example.com").forEach { rpId ->
            val errors = errorsOf(provide(passkey = "true", rpId = rpId))

            assertEquals("config.mfa.passkey.rp_id.invalid", errors.single().messageId, rpId)
        }
    }
}
