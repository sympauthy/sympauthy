package com.sympauthy.config.admin

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.audience.EnabledAudiencesConfig
import io.mockk.every
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class AdminConfigFactoryTest {

    @SpyK
    var parser = ConfigParser()

    private fun factory(vararg audiences: Audience): AdminConfigFactory {
        return AdminConfigFactory(
            AdminConfigParser(parser),
            AdminConfigValidator(),
            EnabledAudiencesConfig(audiences.toList())
        )
    }

    private fun properties(
        enabled: String? = "true",
        integratedUi: String? = "true",
        audience: String? = null
    ): AdminConfigurationProperties {
        return mockk {
            every { this@mockk.enabled } returns enabled
            every { this@mockk.integratedUi } returns integratedUi
            every { this@mockk.audience } returns audience
        }
    }

    @Test
    fun `provideAdminConfig - Produce an EnabledAdminConfig with the audienceId of a valid config`() {
        val audience = Audience(id = "admin", tokenAudience = "admin", firstPartyConsent = FirstPartyConsent.AUTOMATIC)
        val factory = factory(audience)
        val props = properties(audience = "admin")

        val result = factory.provideAdminConfig(props)

        assertInstanceOf(EnabledAdminConfig::class.java, result)
        val config = result as EnabledAdminConfig
        assertTrue(config.enabled)
        assertTrue(config.integratedUi)
        assertEquals("admin", config.audienceId)
    }

    @Test
    fun `provideAdminConfig - Produce a DisabledAdminConfig for a missing audience`() {
        val audience = Audience(
            id = "default",
            tokenAudience = "default",
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
        val factory = factory(audience)
        val props = properties(audience = null)

        val result = factory.provideAdminConfig(props)

        assertInstanceOf(DisabledAdminConfig::class.java, result)
        val errors = (result as DisabledAdminConfig).configurationErrors!!
        assertTrue(errors.any {
            it.message!!.contains("config.admin.audience.missing") || it.message!!.contains("config.missing")
        })
    }

    @Test
    fun `provideAdminConfig - Produce a DisabledAdminConfig for a non-existent audience`() {
        val audience = Audience(
            id = "default",
            tokenAudience = "default",
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
        val factory = factory(audience)
        val props = properties(audience = "admin")

        val result = factory.provideAdminConfig(props)

        assertInstanceOf(DisabledAdminConfig::class.java, result)
        val errors = (result as DisabledAdminConfig).configurationErrors!!
        assertTrue(errors.any { it.message!!.contains("config.admin.audience.not_found") })
    }
}
