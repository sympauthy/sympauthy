package com.sympauthy.config.flow

import com.sympauthy.business.flow.AuthorizationFlow.Companion.DEFAULT_WEB_AUTHORIZATION_FLOW_ID
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.PasskeyConfig
import com.sympauthy.config.urls.DisabledUrlsConfig
import com.sympauthy.config.urls.EnabledUrlsConfig
import com.sympauthy.config.urls.UrlsConfig
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class AuthorizationFlowsConfigFactoryTest {

    @MockK
    lateinit var mfaConfig: MfaConfig

    private val parser = ConfigParser()

    private fun factory(
        urlsConfig: UrlsConfig,
        mfaConfig: MfaConfig = this.mfaConfig
    ): AuthorizationFlowsConfigFactory {
        return AuthorizationFlowsConfigFactory(
            AuthorizationFlowsConfigParser(parser),
            AuthorizationFlowsConfigValidator(),
            urlsConfig,
            mfaConfig
        )
    }

    /** Passkeys created for [rpId], and no other second factor. */
    private fun passkeysFor(rpId: String) =
        EnabledMfaConfig(totp = false, passkey = PasskeyConfig(rpId = rpId), required = false)

    /** [properties] naming every page a flow offering passkeys needs. */
    private fun withPasskeyPages(properties: AuthorizationFlowConfigurationProperties) = properties.apply {
        mfaSelectionForEnrollment = "/mfa/enrollment"
        mfaSelectionForChallenge = "/mfa/challenge"
        mfaPasskeyEnroll = "/mfa/passkey/enroll"
        mfaPasskeyChallenge = "/mfa/passkey"
    }

    private fun errorsOf(result: AuthorizationFlowsConfig): List<ConfigurationException> =
        assertInstanceOf(DisabledAuthorizationFlowsConfig::class.java, result).configurationErrors!!
            .filterIsInstance<ConfigurationException>()

    private fun webFlowProperties(id: String, root: String): AuthorizationFlowConfigurationProperties {
        return AuthorizationFlowConfigurationProperties(id).apply {
            type = "web"
            this.root = root
            signIn = "/sign-in"
            collectClaims = "/claims/edit"
            validateClaims = "/claims/validate"
            error = "/error"
        }
    }

    @Test
    fun `provideAuthorizationFlows - Serve the bundled flow under the deployment root`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))

        val result = factory.provideAuthorizationFlows(emptyList())

        assertInstanceOf(EnabledAuthorizationFlowsConfig::class.java, result)
        val bundledFlow = (result as EnabledAuthorizationFlowsConfig).bundledFlow
        assertEquals(DEFAULT_WEB_AUTHORIZATION_FLOW_ID, bundledFlow.id)
        assertEquals(URI.create("https://auth.example.com/flow/sign-in"), bundledFlow.signInUri)
        assertEquals(URI.create("https://auth.example.com/flow/error"), bundledFlow.errorUri)
        assertSame(bundledFlow, result.flows.first())
    }

    @Test
    fun `provideAuthorizationFlows - Offer the reset pages the bundled flow serves`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))

        val result = factory.provideAuthorizationFlows(emptyList())

        val pages = (result as EnabledAuthorizationFlowsConfig).bundledFlow.resetPassword!!
        assertEquals(URI.create("https://auth.example.com/flow/reset-password"), pages.resetPasswordUri)
        assertEquals(URI.create("https://auth.example.com/flow/reset-password/validate"), pages.validateUri)
        assertEquals(URI.create("https://auth.example.com/flow/reset-password/choose"), pages.chooseUri)
    }

    @Test
    fun `provideAuthorizationFlows - Serve the configured flows beside the bundled one`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))

        val result = factory.provideAuthorizationFlows(
            listOf(webFlowProperties(id = "custom", root = "https://pages.example.com"))
        )

        assertInstanceOf(EnabledAuthorizationFlowsConfig::class.java, result)
        val flows = (result as EnabledAuthorizationFlowsConfig).flows
        assertEquals(listOf(DEFAULT_WEB_AUTHORIZATION_FLOW_ID, "custom"), flows.map { it.id })
        val configuredFlow = flows.last() as InteractiveFlow
        assertEquals(URI.create("https://pages.example.com/sign-in"), configuredFlow.signInUri)
    }

    @Test
    fun `provideAuthorizationFlows - Serve no flow when the deployment root is unusable`() {
        val factory = factory(DisabledUrlsConfig(emptyList()))

        val result = factory.provideAuthorizationFlows(emptyList())

        assertInstanceOf(DisabledAuthorizationFlowsConfig::class.java, result)
    }

    @Test
    fun `provideAuthorizationFlows - Check the flows against a root read and then refused`() {
        val refusedRoot = DisabledUrlsConfig(
            listOf(configExceptionOf("urls.root", "config.urls.root_not_https", "root" to "http://auth.example.com")),
            root = URI.create("http://auth.example.com")
        )
        val factory = factory(refusedRoot, passkeysFor("example.com"))
        val properties = withPasskeyPages(webFlowProperties(id = "custom", root = "https://pages.example.com")).apply {
            mfaPasskeyChallenge = null
        }

        val errors = errorsOf(factory.provideAuthorizationFlows(listOf(properties)))

        assertEquals(listOf("flows.custom.mfa-passkey-challenge"), errors.map { it.key })
    }

    @Test
    fun `provideAuthorizationFlows - Offer the reset pages a flow names all of`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))
        val properties = webFlowProperties(id = "custom", root = "https://pages.example.com").apply {
            resetPassword = "/reset"
            resetPasswordValidate = "/reset/validate"
            resetPasswordChoose = "/reset/choose"
        }

        val result = factory.provideAuthorizationFlows(listOf(properties))

        val flow = (result as EnabledAuthorizationFlowsConfig).flows.last() as InteractiveFlow
        val pages = flow.resetPassword!!
        assertEquals(URI.create("https://pages.example.com/reset"), pages.resetPasswordUri)
        assertEquals(URI.create("https://pages.example.com/reset/validate"), pages.validateUri)
        assertEquals(URI.create("https://pages.example.com/reset/choose"), pages.chooseUri)
    }

    @Test
    fun `provideAuthorizationFlows - Offer no reset on a flow naming none of its pages`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))

        val result = factory.provideAuthorizationFlows(
            listOf(webFlowProperties(id = "custom", root = "https://pages.example.com"))
        )

        val flow = (result as EnabledAuthorizationFlowsConfig).flows.last() as InteractiveFlow
        assertNull(flow.resetPassword)
    }

    @Test
    fun `provideAuthorizationFlows - Refuse a flow naming some of its reset pages, naming each one missing`() {
        val factory = factory(EnabledUrlsConfig(root = URI.create("https://auth.example.com")))
        val properties = webFlowProperties(id = "custom", root = "https://pages.example.com").apply {
            resetPassword = "/reset"
        }

        val result = factory.provideAuthorizationFlows(listOf(properties))

        val errors = assertInstanceOf(DisabledAuthorizationFlowsConfig::class.java, result).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(
            listOf("flows.custom.reset-password-validate", "flows.custom.reset-password-choose"),
            errors.map { it.key }
        )
        assertTrue(errors.all { it.messageId == "config.flow.reset_password.missing" })
    }

    @Test
    fun `provideAuthorizationFlows - Serve the passkey pages of the bundled flow under the deployment root`() {
        val factory = factory(ROOT, passkeysFor("example.com"))

        val result = factory.provideAuthorizationFlows(emptyList())

        val bundledFlow = assertInstanceOf(EnabledAuthorizationFlowsConfig::class.java, result).bundledFlow
        assertEquals(URI.create("https://auth.example.com/flow/mfa/passkey/enroll"), bundledFlow.mfaPasskeyEnrollUri)
        assertEquals(URI.create("https://auth.example.com/flow/mfa/passkey"), bundledFlow.mfaPasskeyChallengeUri)
    }

    @Test
    fun `provideAuthorizationFlows - Accept a flow naming its passkey pages under the domain passkeys are for`() {
        val factory = factory(ROOT, passkeysFor("example.com"))
        val properties = withPasskeyPages(webFlowProperties(id = "custom", root = "https://pages.example.com"))

        val result = factory.provideAuthorizationFlows(listOf(properties))

        val flow = assertInstanceOf(EnabledAuthorizationFlowsConfig::class.java, result).flows.last() as InteractiveFlow
        assertEquals(URI.create("https://pages.example.com/mfa/passkey/enroll"), flow.mfaPasskeyEnrollUri)
    }

    @Test
    fun `provideAuthorizationFlows - Refuse a flow missing a passkey page while passkeys are enabled`() {
        val factory = factory(ROOT, passkeysFor("example.com"))
        val properties = withPasskeyPages(webFlowProperties(id = "custom", root = "https://pages.example.com")).apply {
            mfaPasskeyChallenge = null
        }

        val errors = errorsOf(factory.provideAuthorizationFlows(listOf(properties)))

        assertEquals(listOf("flows.custom.mfa-passkey-challenge"), errors.map { it.key })
        assertEquals("config.flow.mfa.passkey.challenge.missing", errors.single().messageId)
    }

    @Test
    fun `provideAuthorizationFlows - Refuse a flow whose sign-in page is outside the domain passkeys are for`() {
        val factory = factory(ROOT, passkeysFor("example.com"))
        val properties = withPasskeyPages(webFlowProperties(id = "custom", root = "http://localhost:3000"))

        val errors = errorsOf(factory.provideAuthorizationFlows(listOf(properties)))

        assertTrue(errors.all { it.key == "mfa.passkey.rp-id" })
        assertTrue(errors.all { it.messageId == "config.mfa.passkey.rp_id.flow_outside" })
        assertEquals(3, errors.size, "the sign-in page and both passkey pages are outside it")
    }

    @Test
    fun `provideAuthorizationFlows - Refuse the bundled flow where it is served outside the domain passkeys are for`() {
        val factory = factory(ROOT, passkeysFor("other.com"))

        val errors = errorsOf(factory.provideAuthorizationFlows(emptyList()))

        assertTrue(errors.isNotEmpty())
        assertTrue(errors.all { it.messageId == "config.mfa.passkey.rp_id.flow_outside" })
    }

    private companion object {
        val ROOT = EnabledUrlsConfig(root = URI.create("https://auth.example.com"))
    }
}
