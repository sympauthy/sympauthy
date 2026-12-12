package com.sympauthy.business.mfa

/**
 * Where a WebAuthn ceremony takes place: the [challenge] the server issued for it, and the [origins] of the pages it
 * may be made from, each written as a scheme, a host and a port where one is named.
 */
class PasskeyCeremony(
    val challenge: ByteArray,
    val origins: Set<String>
)

/**
 * What a browser answered a registration ceremony with, decoded: the authenticator's attestation of the passkey it
 * created, and the [transports] and the [attachment] the browser reported beside it.
 */
class PasskeyRegistration(
    val clientDataJson: ByteArray,
    val attestationObject: ByteArray,
    val transports: Set<String>,
    val attachment: PasskeyAttachment?
)

/**
 * What a browser answered an authentication ceremony with, decoded: the signature a passkey made over the challenge,
 * the [credentialId] naming that passkey, and the [userHandle] naming its account where the authenticator returned
 * one.
 */
class PasskeyAssertion(
    val credentialId: ByteArray,
    val clientDataJson: ByteArray,
    val authenticatorData: ByteArray,
    val signature: ByteArray,
    val userHandle: ByteArray?
)
