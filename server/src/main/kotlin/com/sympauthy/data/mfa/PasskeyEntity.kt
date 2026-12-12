package com.sympauthy.data.mfa

import com.sympauthy.data.SessionScoped
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("passkeys")
class PasskeyEntity(
    val userId: UUID,
    val credentialId: ByteArray,
    /**
     * The attested credential data the authenticator registered the passkey with: its AAGUID, its credential id and
     * its public key, encoded as the WebAuthn authenticator data carries them.
     */
    val attestedCredentialData: ByteArray,
    /**
     * Whether the passkey lives in the device it was registered from or in a roaming authenticator, as the browser
     * reported it. Null where it reported nothing.
     */
    val authenticatorAttachment: String?,
    val creationDate: LocalDateTime,
    override val sessionId: UUID?
) : SessionScoped {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
