package com.sympauthy.api.flow

import com.sympauthy.business.flow.passkey.PasskeyCreationOptions
import com.sympauthy.business.flow.passkey.PasskeyRequestOptions
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyAttachment
import com.sympauthy.business.mfa.PasskeyRegistration
import jakarta.inject.Singleton
import java.util.Base64

/**
 * Maps the WebAuthn ceremonies of the flow to the JSON WebAuthn serializes them as, and back: every binary value is
 * base64url without padding, and every member is spelled as WebAuthn spells it.
 */
@Singleton
class PasskeyResourceMapper {

    fun toResource(options: PasskeyRequestOptions): PasskeyRequestOptionsResource = PasskeyRequestOptionsResource(
        challenge = encode(options.challenge),
        rpId = options.rpId,
        allowCredentials = options.allowedCredentialIds?.map(::toDescriptor),
        userVerification = REQUIRED
    )

    fun toResource(options: PasskeyCreationOptions): PasskeyCreationOptionsResource = PasskeyCreationOptionsResource(
        rp = PasskeyRelyingPartyResource(id = options.rpId, name = options.rpName),
        user = PasskeyUserResource(
            id = encode(options.userHandle),
            name = options.userName,
            displayName = options.userName
        ),
        challenge = encode(options.challenge),
        pubKeyCredParams = options.algorithms.map { PasskeyCredentialParametersResource(type = PUBLIC_KEY, alg = it) },
        excludeCredentials = options.excludedCredentialIds.map(::toDescriptor),
        authenticatorSelection = PasskeyAuthenticatorSelectionResource(
            residentKey = REQUIRED,
            requireResidentKey = true,
            userVerification = REQUIRED
        ),
        attestation = NONE
    )

    /**
     * [resource] decoded, or null where a member it requires is absent or not base64url.
     */
    fun toAssertionOrNull(resource: PasskeyAssertionInputResource): PasskeyAssertion? {
        val response = resource.response ?: return null
        return PasskeyAssertion(
            credentialId = decodeOrNull(resource.rawId ?: resource.id) ?: return null,
            clientDataJson = decodeOrNull(response.clientDataJson) ?: return null,
            authenticatorData = decodeOrNull(response.authenticatorData) ?: return null,
            signature = decodeOrNull(response.signature) ?: return null,
            userHandle = response.userHandle?.let { decodeOrNull(it) ?: return null }
        )
    }

    /**
     * [resource] decoded, or null where a member it requires is absent or not base64url, or it names an attachment
     * WebAuthn does not define.
     */
    fun toRegistrationOrNull(resource: PasskeyRegistrationInputResource): PasskeyRegistration? {
        val response = resource.response ?: return null
        val attachment = when (resource.authenticatorAttachment) {
            null -> null
            "platform" -> PasskeyAttachment.PLATFORM
            "cross-platform" -> PasskeyAttachment.CROSS_PLATFORM
            else -> return null
        }
        return PasskeyRegistration(
            clientDataJson = decodeOrNull(response.clientDataJson) ?: return null,
            attestationObject = decodeOrNull(response.attestationObject) ?: return null,
            transports = response.transports.orEmpty().toSet(),
            attachment = attachment
        )
    }

    private fun toDescriptor(credentialId: ByteArray) =
        PasskeyCredentialDescriptorResource(type = PUBLIC_KEY, id = encode(credentialId))

    private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun decodeOrNull(value: String?): ByteArray? {
        if (value == null) return null
        return try {
            Base64.getUrlDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        const val PUBLIC_KEY = "public-key"
        const val REQUIRED = "required"
        const val NONE = "none"
    }
}
