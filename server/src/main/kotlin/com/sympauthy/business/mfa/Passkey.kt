package com.sympauthy.business.mfa

import java.time.LocalDateTime
import java.util.*

/**
 * A passkey an account holds: a WebAuthn credential registered with user verification, which proves the account and
 * its second factor at once.
 */
data class Passkey(
    val id: UUID,
    val userId: UUID,
    /**
     * The id the authenticator gave the credential, which a browser names it by in a ceremony.
     */
    val credentialId: ByteArray,
    /**
     * The credential as the authenticator registered it, its public key included, encoded as WebAuthn's attested
     * credential data.
     */
    val attestedCredentialData: ByteArray,
    /**
     * Where the passkey lives, or null where the browser did not say.
     */
    val attachment: PasskeyAttachment?,
    val creationDate: LocalDateTime
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Passkey) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}

/**
 * Where a passkey lives, as the browser registering it reported it: WebAuthn's authenticator attachment.
 */
enum class PasskeyAttachment {
    /**
     * In the device the passkey was registered from, or the account the device syncs it with.
     */
    PLATFORM,

    /**
     * In a security key or a phone the person carries apart from the device.
     */
    CROSS_PLATFORM
}
