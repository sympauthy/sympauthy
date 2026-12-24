package com.sympauthy.api.admin.client

import com.sympauthy.api.admin.receiver.AdminReceiverBackchannelLogoutResource
import com.sympauthy.api.admin.receiver.AdminReceiverResource
import com.sympauthy.api.admin.receiver.AdminReceiverResourceMapper
import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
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
        authorization = ReceiverAuthorization(
            url = URI.create("https://backend.example.com/authorization"),
            secret = "a-shared-secret"
        )
    )

    private fun client(
        allowedScopes: Set<EnabledScope>? = null,
        receivers: List<Receiver> = emptyList(),
        onFailure: AuthorizationWebhookOnFailure = AuthorizationWebhookOnFailure.DENY_ALL
    ) = Client(
        id = "my-app",
        secret = "secret",
        audience = Audience(id = "default", tokenAudience = "default", firstPartyConsent = FirstPartyConsent.AUTOMATIC),
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        authorizationFlow = null,
        allowedScopes = allowedScopes,
        receivers = receivers,
        authorizationWebhookOnFailure = onFailure,
        kind = ClientKind.FIRST_PARTY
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
            client(receivers = listOf(receiver), onFailure = AuthorizationWebhookOnFailure.FALLBACK_TO_RULES)
        )

        assertEquals(
            listOf(
                AdminReceiverResource(
                    id = "backend",
                    url = "https://backend.example.com/authorization",
                    callbacks = listOf("authorization"),
                    backchannelLogout = null
                )
            ),
            resource.receivers
        )
        assertEquals("fallback_to_rules", resource.onFailure)
    }

    @Test
    fun `toResource - Leave the policy absent for a client no receiver authorizes for`() {
        val resource = mapper.toResource(client(onFailure = AuthorizationWebhookOnFailure.FALLBACK_TO_RULES))

        assertEquals(emptyList<AdminReceiverResource>(), resource.receivers)
        assertNull(resource.onFailure)
    }

    @Test
    fun `toResource - Publish where a receiver of backchannel-logout is posted logout tokens, and no URL it lacks`() {
        val logoutReceiver = Receiver(
            id = "app-backend",
            backchannelLogout = ReceiverBackchannelLogout(URI.create("https://app.example.com/backchannel-logout"))
        )

        val resource = mapper.toResource(client(receivers = listOf(logoutReceiver)))

        assertEquals(
            listOf(
                AdminReceiverResource(
                    id = "app-backend",
                    url = null,
                    callbacks = listOf("backchannel_logout"),
                    backchannelLogout = AdminReceiverBackchannelLogoutResource(
                        uri = "https://app.example.com/backchannel-logout"
                    )
                )
            ),
            resource.receivers
        )
        assertNull(resource.onFailure)
    }
}
