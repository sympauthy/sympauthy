package com.sympauthy.config.receiver

import com.sympauthy.config.DeclaredConfigurationKeyReader
import com.sympauthy.config.DeclaredConfigurationKeys
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReceiverConfigurationPropertiesTest {

    private val keys = DeclaredConfigurationKeys(DeclaredConfigurationKeyReader().read())

    @Test
    fun `Where an authorization webhook is sent is declared on a receiver and not on a client`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("receivers.backend.url", "https://backend.example.com"))
        assertEquals(
            listOf("clients.my-app.webhooks.authorization.url"),
            keys.findUnboundKeys("clients.my-app.webhooks.authorization.url", "https://backend.example.com")
        )
        assertEquals(
            listOf("templates.clients.default.webhooks.authorization.secret"),
            keys.findUnboundKeys("templates.clients.default.webhooks.authorization.secret", "a-shared-secret")
        )
    }

    @Test
    fun `Where logout tokens are posted is declared on a receiver`() {
        assertEquals(
            emptyList<String>(),
            keys.findUnboundKeys("receivers.backend.backchannel-logout.uri", "https://backend.example.com/logout")
        )
    }
}
