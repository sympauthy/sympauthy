package com.sympauthy.business.mfa

import com.webauthn4j.converter.AttestationObjectConverter
import com.webauthn4j.converter.util.ObjectConverter
import com.webauthn4j.data.AttestationConveyancePreference
import com.webauthn4j.data.AuthenticatorSelectionCriteria
import com.webauthn4j.data.PublicKeyCredentialCreationOptions
import com.webauthn4j.data.PublicKeyCredentialDescriptor
import com.webauthn4j.data.PublicKeyCredentialParameters
import com.webauthn4j.data.PublicKeyCredentialRequestOptions
import com.webauthn4j.data.PublicKeyCredentialRpEntity
import com.webauthn4j.data.PublicKeyCredentialType
import com.webauthn4j.data.PublicKeyCredentialUserEntity
import com.webauthn4j.data.ResidentKeyRequirement
import com.webauthn4j.data.UserVerificationRequirement
import com.webauthn4j.data.attestation.AttestationObject
import com.webauthn4j.data.attestation.authenticator.AAGUID
import com.webauthn4j.data.attestation.authenticator.AuthenticatorData
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier
import com.webauthn4j.data.client.Origin
import com.webauthn4j.data.client.challenge.DefaultChallenge
import com.webauthn4j.test.authenticator.webauthn.NoneAttestationAuthenticator
import com.webauthn4j.test.authenticator.webauthn.WebAuthnAuthenticatorAdaptor
import com.webauthn4j.test.client.ClientPlatform
import java.security.MessageDigest
import java.security.Signature

/**
 * A browser on [origin] in front of an authenticator holding passkeys in memory, which registers and signs with real
 * keys, each unlocked with user verification unless a ceremony is asked to leave it out.
 */
class PasskeyEmulator(origin: String = "https://auth.example.com") {

    private val objectConverter = ObjectConverter()

    private val authenticator = NoneAttestationAuthenticator(AAGUID.ZERO, 0, true, objectConverter)

    private val platform = ClientPlatform(Origin.create(origin), WebAuthnAuthenticatorAdaptor(authenticator))

    private val userVerification = UserVerificationRequirement.REQUIRED

    /**
     * Create a passkey for the domain [rpId] and the user [userHandle], signing [challenge], with an algorithm the
     * server offers, and say the user was verified unless [userVerified] is false.
     */
    fun register(
        rpId: String,
        userHandle: ByteArray,
        challenge: ByteArray,
        userVerified: Boolean = true
    ): PasskeyRegistration {
        val options = PublicKeyCredentialCreationOptions(
            PublicKeyCredentialRpEntity(rpId, rpId),
            PublicKeyCredentialUserEntity(userHandle, "ada", "ada"),
            DefaultChallenge(challenge),
            PasskeyManager.ALGORITHMS.map {
                PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.create(it))
            },
            null,
            emptyList(),
            AuthenticatorSelectionCriteria(null, true, ResidentKeyRequirement.REQUIRED, userVerification),
            AttestationConveyancePreference.NONE,
            null
        )
        val response = platform.create(options).response!!
        return PasskeyRegistration(
            clientDataJson = response.clientDataJSON,
            attestationObject = if (userVerified) {
                response.attestationObject
            } else {
                withoutUserVerified(response.attestationObject)
            },
            transports = emptySet(),
            attachment = PasskeyAttachment.PLATFORM
        )
    }

    /**
     * Sign [challenge] for the domain [rpId] with the passkey registered under [credentialId], and say the user was
     * verified unless [userVerified] is false. Where [resigned], the passkey signs again what the authenticator data
     * then says, as it must where the flag was cleared.
     */
    fun sign(
        rpId: String,
        credentialId: ByteArray,
        challenge: ByteArray,
        userVerified: Boolean = true,
        resigned: Boolean = !userVerified
    ): PasskeyAssertion {
        val options = PublicKeyCredentialRequestOptions(
            DefaultChallenge(challenge),
            null,
            rpId,
            listOf(PublicKeyCredentialDescriptor(PublicKeyCredentialType.PUBLIC_KEY, credentialId, null)),
            userVerification,
            null
        )
        val credential = platform.get(options)
        val response = credential.response!!
        val assertion = PasskeyAssertion(
            credentialId = credential.rawId,
            clientDataJson = response.clientDataJSON,
            authenticatorData = response.authenticatorData,
            signature = response.signature,
            userHandle = response.userHandle
        )
        return if (resigned) resign(assertion, userVerified) else assertion
    }

    /**
     * [attestationObject] saying the user was not verified. A registration attested with `none` signs nothing, so
     * clearing the flag is all it takes.
     */
    private fun withoutUserVerified(attestationObject: ByteArray): ByteArray {
        val converter = AttestationObjectConverter(objectConverter)
        val attestation = converter.convert(attestationObject)!!
        val data = attestation.authenticatorData
        val cleared = AuthenticatorData(
            data.rpIdHash,
            (data.flags.toInt() and AuthenticatorData.BIT_UV.toInt().inv()).toByte(),
            data.signCount,
            data.attestedCredentialData,
            data.extensions
        )
        return converter.convertToBytes(AttestationObject(cleared, attestation.attestationStatement))
    }

    /**
     * [assertion] saying the user was verified only where [userVerified], signed again by the passkey over what it now
     * says.
     */
    private fun resign(assertion: PasskeyAssertion, userVerified: Boolean): PasskeyAssertion {
        val authenticatorData = assertion.authenticatorData.copyOf()
        val flags = authenticatorData[FLAGS_OFFSET].toInt()
        val uv = AuthenticatorData.BIT_UV.toInt()
        authenticatorData[FLAGS_OFFSET] = (if (userVerified) flags or uv else flags and uv.inv()).toByte()
        val privateKey = authenticator.lookup(assertion.credentialId).privateKey.privateKey
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(authenticatorData)
            update(MessageDigest.getInstance("SHA-256").digest(assertion.clientDataJson))
            sign()
        }
        return PasskeyAssertion(
            credentialId = assertion.credentialId,
            clientDataJson = assertion.clientDataJson,
            authenticatorData = authenticatorData,
            signature = signature,
            userHandle = assertion.userHandle
        )
    }

    private companion object {
        /**
         * Where the flags sit in authenticator data: right after the 32 bytes hashing the domain.
         */
        const val FLAGS_OFFSET = 32
    }
}
