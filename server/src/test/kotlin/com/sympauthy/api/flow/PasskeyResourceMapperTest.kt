package com.sympauthy.api.flow

import com.sympauthy.business.flow.passkey.PasskeyCreationOptions
import com.sympauthy.business.mfa.PasskeyAttachment
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PasskeyResourceMapperTest {

    private val mapper = PasskeyResourceMapper()

    @Test
    fun `toResource - Asks for a discoverable passkey unlocked by user verification, attested by nothing`() {
        val resource = mapper.toResource(
            PasskeyCreationOptions(
                challenge = byteArrayOf(-1, 0, 1),
                rpId = "example.com",
                rpName = "auth.example.com",
                userHandle = byteArrayOf(4),
                userName = "ada@example.com",
                algorithms = listOf(-7, -8, -257),
                excludedCredentialIds = listOf(byteArrayOf(5))
            )
        )

        assertEquals("_wAB", resource.challenge, "base64url, without padding")
        assertEquals(listOf(-7L, -8L, -257L), resource.pubKeyCredParams.map { it.alg })
        assertEquals(listOf("BQ"), resource.excludeCredentials.map { it.id })
        assertEquals("required", resource.authenticatorSelection.residentKey)
        assertEquals("required", resource.authenticatorSelection.userVerification)
        assertEquals("none", resource.attestation)
    }

    @Test
    fun `toRegistrationOrNull - Decodes what the browser answered, and where the passkey lives`() {
        val registration = mapper.toRegistrationOrNull(
            PasskeyRegistrationInputResource(
                id = "AQ",
                rawId = "AQ",
                type = "public-key",
                authenticatorAttachment = "cross-platform",
                response = PasskeyRegistrationResponseInputResource(
                    clientDataJson = "AQI",
                    attestationObject = "AwQ",
                    transports = listOf("usb")
                )
            )
        )!!

        assertArrayEquals(byteArrayOf(1, 2), registration.clientDataJson)
        assertArrayEquals(byteArrayOf(3, 4), registration.attestationObject)
        assertEquals(PasskeyAttachment.CROSS_PLATFORM, registration.attachment)
    }

    @Test
    fun `toRegistrationOrNull - Refuses an attachment WebAuthn does not define`() {
        assertNull(
            mapper.toRegistrationOrNull(
                PasskeyRegistrationInputResource(
                    id = null,
                    rawId = null,
                    type = null,
                    authenticatorAttachment = "pocket",
                    response = PasskeyRegistrationResponseInputResource("AQI", "AwQ", null)
                )
            )
        )
    }

    @Test
    fun `toAssertionOrNull - Refuses a member that is not base64url`() {
        assertNull(
            mapper.toAssertionOrNull(
                PasskeyAssertionInputResource(
                    id = "AQ",
                    rawId = "AQ",
                    type = "public-key",
                    response = PasskeyAssertionResponseInputResource(
                        clientDataJson = "not base64url!",
                        authenticatorData = "AQ",
                        signature = "AQ",
                        userHandle = null
                    )
                )
            )
        )
    }

    @Test
    fun `toAssertionOrNull - Decodes the credential, the signature and the user it names`() {
        val assertion = mapper.toAssertionOrNull(
            PasskeyAssertionInputResource(
                id = "AQ",
                rawId = "Ag",
                type = "public-key",
                response = PasskeyAssertionResponseInputResource(
                    clientDataJson = "Aw",
                    authenticatorData = "BA",
                    signature = "BQ",
                    userHandle = "Bg"
                )
            )
        )!!

        assertArrayEquals(byteArrayOf(2), assertion.credentialId, "the raw id names the credential")
        assertArrayEquals(byteArrayOf(5), assertion.signature)
        assertArrayEquals(byteArrayOf(6), assertion.userHandle)
    }
}
