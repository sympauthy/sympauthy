package com.sympauthy.config.receiver

import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigTemplateResolver
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.urls.EnabledUrlsConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import java.net.URI

class ReceiversConfigFactoryTest {

    private val factory = ReceiversConfigFactory(
        ReceiversConfigParser(ConfigParser(), ConfigTemplateResolver()),
        ReceiversConfigValidator(),
        EnabledUrlsConfig(root = URI.create("https://auth.example.com"))
    )

    private fun properties(
        id: String = "backend",
        url: String? = "https://backend.example.com/authorization",
        secret: String? = "a-shared-secret",
        callbacks: List<String>? = listOf("authorization")
    ) = ReceiverConfigurationProperties(id).apply {
        this.url = url
        this.secret = secret
        this.callbacks = callbacks
    }

    private fun errorsOf(vararg properties: ReceiverConfigurationProperties): List<Pair<String, String>> {
        val result = factory.provideReceivers(properties.toList())
        return assertInstanceOf(DisabledReceiversConfig::class.java, result)
            .configurationErrors!!
            .map { (it as ConfigurationException).key to it.messageId }
    }

    @Test
    fun `provideReceivers - Declare a receiver of the authorization callback`() {
        val result = factory.provideReceivers(listOf(properties()))

        assertEquals(
            listOf(
                Receiver(
                    id = "backend",
                    url = URI.create("https://backend.example.com/authorization"),
                    secret = "a-shared-secret",
                    callbacks = setOf(Callback.AUTHORIZATION)
                )
            ),
            assertInstanceOf(EnabledReceiversConfig::class.java, result).receivers
        )
    }

    @Test
    fun `provideReceivers - Resolve the root URL in the URL of a receiver`() {
        val result = factory.provideReceivers(listOf(properties(url = "\${urls.root}/hook")))

        assertEquals(
            URI.create("https://auth.example.com/hook"),
            assertInstanceOf(EnabledReceiversConfig::class.java, result).receivers.single().url
        )
    }

    @Test
    fun `provideReceivers - Refuse a URL written against the URIs of a client`() {
        assertEquals(
            listOf("receivers.backend.url" to "config.unknown_template"),
            errorsOf(properties(url = "\${client.uris.root}/hook"))
        )
    }

    @Test
    fun `provideReceivers - Refuse a receiver of the authorization callback without a URL or a secret`() {
        assertEquals(
            listOf("receivers.backend.url" to "config.missing", "receivers.backend.secret" to "config.missing"),
            errorsOf(properties(url = null, secret = null))
        )
    }

    @Test
    fun `provideReceivers - Refuse a URL that is not absolute and a blank secret`() {
        assertEquals(
            listOf("receivers.backend.url" to "config.invalid_url", "receivers.backend.secret" to "config.empty"),
            errorsOf(properties(url = "/authorization", secret = " "))
        )
    }

    @Test
    fun `provideReceivers - Refuse a receiver declaring no callback`() {
        assertEquals(
            listOf(
                "receivers.backend.callbacks" to "config.receiver.callbacks.empty",
                "receivers.other.callbacks" to "config.receiver.callbacks.empty"
            ),
            errorsOf(properties(callbacks = emptyList()), properties(id = "other", callbacks = null))
        )
    }

    @Test
    fun `provideReceivers - Refuse a callback the server does not make, and one declared twice`() {
        assertEquals(
            listOf(
                "receivers.backend.callbacks[1]" to "config.invalid_enum_value",
                "receivers.backend.callbacks[2]" to "config.receiver.callbacks.duplicate"
            ),
            errorsOf(properties(callbacks = listOf("authorization", "nothing", "authorization")))
        )
    }

    @Test
    fun `provideReceivers - Refuse a URL of a scheme other than HTTP, or naming no host`() {
        assertEquals(
            listOf("receivers.backend.url" to "config.invalid_url", "receivers.other.url" to "config.invalid_url"),
            errorsOf(properties(url = "ftp://backend.example.com"), properties(id = "other", url = "https:/hook"))
        )
    }

    @Test
    fun `provideReceivers - Refuse a receiver named after the key health publishes its impact under`() {
        assertEquals(
            listOf("receivers.impact" to "config.health_reserved_identifier"),
            errorsOf(properties(id = "impact"))
        )
    }
}
