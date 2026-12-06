package com.sympauthy.platform.mail

import com.sympauthy.business.branding.manager.BrandManager
import com.sympauthy.business.branding.manager.BrandTokenResolver
import com.sympauthy.business.branding.manager.MailBrandResolver
import com.sympauthy.business.branding.model.Brand
import com.sympauthy.business.branding.model.BrandAsset
import com.sympauthy.business.branding.model.DarkMode
import com.sympauthy.business.branding.model.pngOf
import com.sympauthy.config.ui.EnabledUIConfig
import com.sympauthy.config.ui.ThemeConfig
import com.sympauthy.config.urls.DisabledUrlsConfig
import com.sympauthy.config.urls.EnabledUrlsConfig
import freemarker.template.Configuration
import io.micronaut.context.i18n.ResourceBundleMessageSource
import io.micronaut.core.io.ResourceResolver
import io.micronaut.serde.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.StringWriter
import java.net.URI
import java.time.LocalDateTime
import java.util.*

/**
 * The mail templates rendered as the server renders them, with the mail bundle and the design system's tokens it
 * ships: a key the bundle lacks or a token the kit reads and the tokens lack fails the rendering, as it would fail
 * every mail sent.
 */
class MailKitTest {

    private val freemarker = Configuration(Configuration.DEFAULT_INCOMPATIBLE_IMPROVEMENTS).apply {
        setClassForTemplateLoading(MailKitTest::class.java, "/views")
        defaultEncoding = "UTF-8"
    }

    private val root = "https://auth.example.com"

    private class Rendered(val html: String, val brand: Map<String, Any>)

    private fun render(
        template: String,
        parameters: Map<String, String>,
        darkMode: DarkMode = DarkMode.AUTO,
        displayName: String? = null,
        withLogo: Boolean = false
    ): Rendered {
        val config = EnabledUIConfig(
            displayName = displayName,
            icon = null,
            logo = null,
            logoDark = null,
            theme = ThemeConfig(darkMode, emptyMap(), emptyMap())
        )
        val brandManager = mockk<BrandManager> {
            every { brand } returns Brand(displayName, darkMode)
            if (withLogo) every { getMailImage(any()) } returns BrandAsset(pngOf(200, 100), "image/png")
        }
        val urls = if (withLogo) EnabledUrlsConfig(URI.create(root)) else DisabledUrlsConfig(emptyList())
        val tokenResolver = BrandTokenResolver(ResourceResolver(), ObjectMapper.getDefault(), config)
        val factory = TemplatedMailBuilderFactory(
            defaultFrom = null,
            messageSource = ResourceBundleMessageSource("mail_messages"),
            mailBrandSource = MailBrandResolver(tokenResolver, brandManager, urls)
        )
        val model = factory.builder(
            template = "mails/$template",
            locale = Locale.US,
            parameters = parameters,
            expirationDate = LocalDateTime.now().plusMinutes(15)
        ).model
        val html = StringWriter().also { freemarker.getTemplate("mails/$template.ftl").process(model, it) }
        @Suppress("UNCHECKED_CAST")
        return Rendered(html.toString(), model.getValue(TemplatedMailBuilder.BRAND_MODEL_KEY) as Map<String, Any>)
    }

    private val code = mapOf("code" to "123456")
    private val providers = mapOf("providers" to "Google or Discord")
    private val changedAt = mapOf("changedAt" to "15 November 2026 at 09:56 UTC")

    private val everyMail = listOf(
        Mail.CLAIM_VALIDATION.template to code,
        Mail.PASSWORD_RESET_CODE.template to code,
        Mail.PASSWORD_RESET_NO_ACCOUNT.template to emptyMap(),
        Mail.PASSWORD_RESET_NO_PASSWORD.template to providers,
        Mail.PASSWORD_RESET_NO_PASSWORD.template to mapOf("providers" to ""),
        Mail.PASSWORD_CHANGED.template to changedAt
    )

    @Test
    fun `Every mail this server sends is among the mails rendered here`() {
        assertEquals(Mail.entries.map(Mail::template).toSet(), everyMail.map { it.first }.toSet())
    }

    @Test
    fun `Every mail renders under every brand a deployment may configure`() {
        everyMail.forEach { (template, parameters) ->
            DarkMode.entries.forEach { darkMode ->
                listOf(null, "Acme").forEach { displayName ->
                    listOf(false, true).forEach { withLogo ->
                        val html = render(template, parameters, darkMode, displayName, withLogo).html
                        assertTrue(html.startsWith("<!DOCTYPE html>"), "$template under $darkMode")
                        if (withLogo) assertTrue("$root/branding/logo.png?v=" in html, "$template shows its logo")
                    }
                }
            }
        }
    }

    @Test
    fun `A mail carries its code in groups of three, copied as one string`() {
        val html = render("validation_code", code).html

        assertTrue(">123<span style=\"padding-left:16px;\">456</span><" in html)
    }

    @Test
    fun `A mail telling an account it has no password names the providers it was given`() {
        val html = render(Mail.PASSWORD_RESET_NO_PASSWORD.template, providers).html

        assertTrue("Google or Discord" in html)
        assertTrue("class=\"sa-bg-primary-subtle\"" in html, "the way back in stands out in a notice")
    }

    @Test
    fun `A mail telling an account with no provider it has no password points to none`() {
        val html = render(Mail.PASSWORD_RESET_NO_PASSWORD.template, mapOf("providers" to "")).html

        assertTrue("class=\"sa-bg-primary-subtle\"" !in html)
    }

    @Test
    fun `A mail saying the password changed carries when it was given`() {
        val html = render(Mail.PASSWORD_CHANGED.template, changedAt).html

        assertTrue("15 November 2026 at 09:56 UTC" in html)
    }

    @Test
    fun `A mail escapes the name a deployment configured`() {
        val html = render("validation_code", code, displayName = "Acme & <Co>").html

        assertTrue("Acme &amp; &lt;Co&gt;" in html)
        assertTrue("<Co>" !in html)
    }

    @Test
    fun `Every colour a mail paints is repainted where the device is dark`() {
        everyMail.forEach { (template, parameters) ->
            val rendered = render(template, parameters, withLogo = true)
            @Suppress("UNCHECKED_CAST")
            val dark = rendered.brand.getValue("dark") as Map<String, String>

            val painted = Regex("""class="([^"]*)"""").findAll(rendered.html)
                .flatMap { it.groupValues[1].split(" ") }
                .mapNotNull { Regex("""^sa-(bg|fg|bd)-(.+)$""").matchEntire(it)?.destructured }
                .toSet()

            painted.filter { (_, token) -> token in dark }.forEach { (kind, token) ->
                assertTrue(".sa-$kind-$token {" in rendered.html, "$template paints sa-$kind-$token, never repainted")
            }
        }
    }
}
