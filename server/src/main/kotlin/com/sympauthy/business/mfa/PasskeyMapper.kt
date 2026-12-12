package com.sympauthy.business.mfa

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.data.mfa.PasskeyEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [PasskeyEntity] to the [Passkey] business model.
 *
 * If the row holds no identifier, or an attachment no [PasskeyAttachment] is named, an internal [BusinessException]
 * "mapper.passkey.invalid_property" is thrown.
 */
@Singleton
class PasskeyMapper {

    fun toPasskey(entity: PasskeyEntity): Passkey {
        return Passkey(
            id = entity.id ?: throw invalidProperty("id"),
            userId = entity.userId,
            credentialId = entity.credentialId.copyOf(),
            attestedCredentialData = entity.attestedCredentialData.copyOf(),
            attachment = entity.authenticatorAttachment?.let { attachment ->
                PasskeyAttachment.entries.firstOrNull { it.name == attachment }
                    ?: throw invalidProperty("authenticatorAttachment")
            },
            creationDate = entity.creationDate
        )
    }

    private fun invalidProperty(property: String) = internalBusinessExceptionOf(
        detailsId = "mapper.passkey.invalid_property",
        values = arrayOf("property" to property)
    )
}
