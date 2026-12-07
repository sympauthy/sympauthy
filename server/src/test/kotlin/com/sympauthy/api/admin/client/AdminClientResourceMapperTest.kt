package com.sympauthy.api.admin.client

import com.sympauthy.api.admin.receiver.AdminReceiverResource
import com.sympauthy.api.admin.receiver.AdminReceiverResourceMapper
import com.sympauthy.business.audience.Audience
import com.sympauthy.business.client.AuthorizationWebhook
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.EnabledScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.URI

class AdminClientResourceMapperTest {

    private val mapper = AdminClientResourceMapper(AdminReceiverResourceMapper())

    private val receiver = Receiver(
        id = "backend",
        url = URI.create("https://backend.example.com/authorization"),
        secret = "a-shared-secret",
        callbacks = setOf(Callback.AUTHORIZATION)
    )

    private fun client(
        allowedScopes: Set<EnabledScope>? = null,
        receivers: List<Receiver> = emptyList(),
        authorizationWebhook: AuthorizationWebhook? = null
    ) = Client(
        id = "my-app",
        secret = "secret",
        audience = Audience(id = "default", tokenAudience = "default"),
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        authorizationFlow = null,
        allowedScopes = allowedScopes,
        receivers = receivers,
        authorizationWebhook = authorizationWebhook
    )

    @Test
    fun `toResource - Leave allowed scopes absent when the configuration does not restrict them`() {
        val resource = mapper.toResource(client(allowedScopes = null))

        assertNull(resource.allowedScopes)
    }

    @Test
    fun `toResource - Publish allowed scopes as empty when the configuration allows none`() {
        val resource = mapper.toResource(client(allowedScopes = emptySet()))

        assertEquals(emptyList<String>(), resource.allowedScopes)
    }

    @Test
    fun `toResource - Publish the allowed scopes the configuration names`() {
        val resource = mapper.toResource(client(allowedScopes = setOf(ConsentableUserScope("profile"))))

        assertEquals(listOf("profile"), resource.allowedScopes)
    }

    @Test
    fun `toResource - Publish the receivers of the client without their secret, and its policy`() {
        val resource = mapper.toResource(
            client(
                receivers = listOf(receiver),
                authorizationWebhook = AuthorizationWebhook(receiver, AuthorizationWebhookOnFailure.FALLBACK_TO_RULES)
            )
        )

        assertEquals(
            listOf(
                AdminReceiverResource(
                    id = "backend",
                    url = "https://backend.example.com/authorization",
                    callbacks = listOf("authorization")
                )
            ),
            resource.receivers
        )
        assertEquals("fallback_to_rules", resource.onFailure)
    }

    @Test
    fun `toResource - Leave the policy absent for a client no receiver authorizes for`() {
        val resource = mapper.toResource(client())

        assertEquals(emptyList<AdminReceiverResource>(), resource.receivers)
        assertNull(resource.onFailure)
    }
}
