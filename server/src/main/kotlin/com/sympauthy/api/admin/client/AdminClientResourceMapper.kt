package com.sympauthy.api.admin.client

import com.sympauthy.api.admin.receiver.AdminReceiverResourceMapper
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.scope.Scope
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class AdminClientResourceMapper(
    @Inject private val receiverMapper: AdminReceiverResourceMapper
) {

    fun toSummaryResource(client: Client): AdminClientSummaryResource {
        return AdminClientSummaryResource(
            clientId = client.id,
            displayName = client.displayName,
            type = toClientType(client.public),
            audienceId = client.audience.id,
            allowedRedirectUris = client.allowedRedirectUris,
        )
    }

    fun toResource(client: Client): AdminClientResource {
        return AdminClientResource(
            clientId = client.id,
            displayName = client.displayName,
            type = toClientType(client.public),
            kind = client.kind.wireName,
            audienceId = client.audience.id,
            allowedGrantTypes = client.allowedGrantTypes.map(::toGrantType),
            authorizationFlowId = client.authorizationFlow?.id,
            allowedScopes = client.allowedScopes?.map(::toScope),
            defaultScopes = client.defaultScopes?.map(::toScope) ?: emptyList(),
            allowedRedirectUris = client.allowedRedirectUris,
            returnUri = client.returnUri,
            allowedReturnUris = client.allowedReturnUris,
            allowedPostLogoutRedirectUris = client.allowedPostLogoutRedirectUris,
            receivers = client.receivers.map(receiverMapper::toResource),
            onFailure = client.authorizationWebhookOnFailure.wireName
                .takeIf { client.authorizationWebhookReceiver != null },
        )
    }

    /**
     * Publish [client] as a record naming it is published with: its identifier, and the display name the
     * configuration gives it where it gives one.
     */
    fun toReferenceResource(client: ClientReference) = AdminClientReferenceResource(
        id = client.id,
        displayName = client.displayName
    )

    fun toClientType(public: Boolean): String = if (public) "public" else "confidential"

    fun toScope(scope: Scope): String = scope.scope

    fun toGrantType(grantType: GrantType): String = grantType.wireName
}
