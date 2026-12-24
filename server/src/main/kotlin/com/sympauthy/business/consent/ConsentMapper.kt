package com.sympauthy.business.consent

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.data.consent.ConsentEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [ConsentEntity] to the [Consent] business model.
 *
 * If the row holds no identifier, or an actor [ConsentRevokedBy] does not name, an internal
 * [BusinessException] "mapper.consent.invalid_property" is thrown.
 */
@Singleton
class ConsentMapper {

    fun toConsent(entity: ConsentEntity): Consent {
        return Consent(
            id = entity.id ?: throw invalidProperty("id"),
            userId = entity.userId,
            audienceId = entity.audienceId,
            clientId = entity.clientId,
            promptedByClientId = entity.promptedByClientId,
            scopes = toScopeList(entity.scopes),
            userConsentedScopes = toScopeList(entity.userConsentedScopes),
            consentedAt = entity.consentedAt,
            updatedAt = entity.updatedAt,
            revokedAt = entity.revokedAt,
            revokedBy = toConsentRevokedBy(entity.revokedBy),
            revokedById = entity.revokedById,
        )
    }

    fun toScopeList(scopes: Array<String>): List<String> = scopes.toList()

    /**
     * The actor [value] names, or null where the consent is still active.
     *
     * A value [ConsentRevokedBy] does not name throws an internal [BusinessException]
     * "mapper.consent.invalid_property".
     */
    fun toConsentRevokedBy(value: String?): ConsentRevokedBy? = value?.let {
        try {
            ConsentRevokedBy.valueOf(it)
        } catch (_: IllegalArgumentException) {
            throw invalidProperty("revokedBy")
        }
    }

    private fun invalidProperty(invalidProperty: String): BusinessException {
        return internalBusinessExceptionOf(
            detailsId = "mapper.consent.invalid_property",
            values = arrayOf("property" to invalidProperty)
        )
    }
}
