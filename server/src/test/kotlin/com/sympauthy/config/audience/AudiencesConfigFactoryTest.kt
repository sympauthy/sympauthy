package com.sympauthy.config.audience

import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class AudiencesConfigFactoryTest {

    private val factory = AudiencesConfigFactory(AudiencesConfigParser(ConfigParser()), AudiencesConfigValidator())

    private fun audience(id: String, firstPartyConsent: String?) = AudienceConfigurationProperties(id).apply {
        this.firstPartyConsent = firstPartyConsent
    }

    private fun errorsOf(config: AudiencesConfig) = assertInstanceOf(DisabledAudiencesConfig::class.java, config)
        .configurationErrors!!
        .map { (it as ConfigurationException).key to it.messageId }

    @Test
    fun `provideAudiences - Read how each audience obtains its first-party consent`() {
        val config = factory.provideAudiences(listOf(audience("shop", "automatic"), audience("bank", "prompted")))

        val audiences = assertInstanceOf(EnabledAudiencesConfig::class.java, config).audiences
        assertEquals(
            listOf(FirstPartyConsent.AUTOMATIC, FirstPartyConsent.PROMPTED),
            audiences.map { it.firstPartyConsent }
        )
    }

    @Test
    fun `provideAudiences - Refuse an audience stating no first-party consent`() {
        val config = factory.provideAudiences(listOf(audience("shop", null)))

        assertEquals(listOf("audiences.shop.first-party-consent" to "config.missing"), errorsOf(config))
    }

    @Test
    fun `provideAudiences - Refuse a first-party consent this server does not know`() {
        val config = factory.provideAudiences(listOf(audience("shop", "never")))

        assertEquals(listOf("audiences.shop.first-party-consent" to "config.invalid_enum_value"), errorsOf(config))
    }
}
