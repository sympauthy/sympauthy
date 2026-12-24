package com.sympauthy.api.admin.user

import com.sympauthy.api.admin.client.AdminClientResourceMapper
import com.sympauthy.business.collection.ConsentCollectionManager.ConsentWithClient
import com.sympauthy.business.consent.ConsentRevokedBy
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class AdminConsentResourceMapper(
    @Inject private val clientMapper: AdminClientResourceMapper
) {

    fun toResource(consentWithClient: ConsentWithClient): AdminConsentResource {
        val (consent, client, promptedByClient) = consentWithClient
        return AdminConsentResource(
            consentId = consent.id,
            userId = consent.userId,
            client = client?.let(clientMapper::toReferenceResource),
            audienceId = consent.audienceId,
            promptedByClient = clientMapper.toReferenceResource(promptedByClient),
            scopes = consent.scopes,
            userConsentedScopes = consent.userConsentedScopes,
            consentedAt = consent.consentedAt,
            updatedAt = consent.updatedAt,
            revokedAt = consent.revokedAt,
            revokedBy = toRevokedByString(consent.revokedBy),
            revokedById = consent.revokedById,
        )
    }

    fun toRevokedByString(value: ConsentRevokedBy?): String? = value?.wireName
}
