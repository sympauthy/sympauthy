package com.sympauthy.config.client

import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.config.ConfigParsingContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.URI

class ClientTemplatesConfigValidatorTest {

    private val validator = ClientTemplatesConfigValidator(ClientConfigFieldValidator())

    private fun receiver(id: String) = Receiver(
        id = id,
        authorization = ReceiverAuthorization(
            url = URI.create("https://$id.example.com/authorization"),
            secret = "$id-secret"
        )
    )

    private val receiversById = listOf(receiver("backend"), receiver("other")).associateBy(Receiver::id)

    private fun template(receivers: List<String>?, onFailure: AuthorizationWebhookOnFailure?) = ParsedClientTemplate(
        id = "apps",
        audienceId = null,
        isPublic = null,
        allowedGrantTypes = null,
        authorizationFlowId = null,
        allowedRedirectUris = null,
        returnUri = null,
        allowedReturnUris = null,
        allowedPostLogoutRedirectUris = null,
        allowedScopes = null,
        defaultScopes = null,
        receivers = receivers,
        authorizationWebhookOnFailure = onFailure
    )

    private fun validate(
        template: ParsedClientTemplate
    ): Pair<Map<String, ClientTemplate>, List<Pair<String, String>>> {
        val ctx = ConfigParsingContext()
        val templates = validator.validate(ctx, listOf(template), emptyMap(), emptyMap(), receiversById)
        return templates to ctx.errors.map { it.key to it.messageId }
    }

    @Test
    fun `validate - Let a template writing no list set the policy of every client built from it`() {
        val (templates, errors) = validate(template(null, AuthorizationWebhookOnFailure.FALLBACK_TO_RULES))

        assertEquals(emptyList<Pair<String, String>>(), errors)
        assertEquals(
            AuthorizationWebhookOnFailure.FALLBACK_TO_RULES,
            templates.getValue("apps").authorizationWebhookOnFailure
        )
    }

    @Test
    fun `validate - Refuse the policy of a template writing a list no receiver of the authorization callback is in`() {
        val (_, errors) = validate(template(emptyList(), AuthorizationWebhookOnFailure.FALLBACK_TO_RULES))

        assertEquals(
            listOf(
                "templates.clients.apps.webhooks.authorization.on-failure" to
                    "config.client.webhooks.authorization.on_failure.unnecessary"
            ),
            errors
        )
    }

    @Test
    fun `validate - Refuse a template listing two receivers of the authorization callback where it wrote them`() {
        val (_, errors) = validate(template(listOf("backend", "other"), null))

        assertEquals(
            listOf("templates.clients.apps.receivers" to "config.client.receivers.authorization_declared_twice"),
            errors
        )
    }
}
