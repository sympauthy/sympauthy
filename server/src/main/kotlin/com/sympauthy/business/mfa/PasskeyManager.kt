package com.sympauthy.business.mfa

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.user.User
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.PasskeyConfig
import com.sympauthy.data.mfa.PasskeyEntity
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.platform.isRowAlreadyThere
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.webauthn4j.WebAuthnManager
import com.webauthn4j.converter.AttestedCredentialDataConverter
import com.webauthn4j.converter.util.ObjectConverter
import com.webauthn4j.credential.CredentialRecordImpl
import com.webauthn4j.data.AuthenticationParameters
import com.webauthn4j.data.AuthenticationRequest
import com.webauthn4j.data.PublicKeyCredentialParameters
import com.webauthn4j.data.PublicKeyCredentialType
import com.webauthn4j.data.RegistrationParameters
import com.webauthn4j.data.RegistrationRequest
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier
import com.webauthn4j.data.client.Origin
import com.webauthn4j.data.client.challenge.DefaultChallenge
import com.webauthn4j.server.ServerProperty
import com.webauthn4j.util.exception.WebAuthnException
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.util.*

/**
 * Manager of the passkeys an account holds: registering one, verifying an assertion one signed, and removing one.
 *
 * Every ceremony is verified with user verification required, so a passkey that verified proves both the device the
 * person holds and the fingerprint, face or PIN unlocking it. Attestation is not verified: the server trusts no
 * authenticator more than another. The signature counter is not checked, since a synced passkey reports 0 on every
 * use.
 */
@Singleton
open class PasskeyManager(
    @Inject private val passkeyRepository: PasskeyRepository,
    @Inject private val passkeyMapper: PasskeyMapper,
    @Inject private val grantManager: GrantManager,
    @Inject private val auditManager: AuditManager,
    @Inject private val lockManager: LockManager,
    @Inject private val uncheckedMfaConfig: MfaConfig
) {

    private val objectConverter = ObjectConverter()

    private val attestedCredentialDataConverter = AttestedCredentialDataConverter(objectConverter)

    private val webAuthnManager = WebAuthnManager.createNonStrictWebAuthnManager(objectConverter).apply {
        authenticationDataVerifier.maliciousCounterValueHandler = { _ -> }
    }

    /**
     * How passkeys are created and used, or null where they are not enabled — or the MFA configuration is refused,
     * which enables nothing.
     */
    val passkeyConfigOrNull: PasskeyConfig?
        get() = (uncheckedMfaConfig as? EnabledMfaConfig)?.passkey

    /**
     * Whether passkeys are enabled: offered, and accepted.
     */
    val enabled: Boolean
        get() = passkeyConfigOrNull != null

    /**
     * The passkeys the account [userId] holds, those a sign-up is still creating included.
     */
    suspend fun findByUserId(userId: UUID): List<Passkey> =
        passkeyRepository.findByUserId(userId).map(passkeyMapper::toPasskey)

    /**
     * Whether the account [userId] holds a passkey, whether or not passkeys are enabled.
     */
    suspend fun isEnrolled(userId: UUID): Boolean = passkeyRepository.existsByUserId(userId)

    /**
     * The accounts among [userIds] holding a passkey.
     */
    suspend fun findEnrolledUserIds(userIds: Collection<UUID>): Set<UUID> {
        if (userIds.isEmpty()) return emptySet()
        return passkeyRepository.findUserIdsByUserIdIn(userIds).toSet()
    }

    /**
     * The passkey registered under [credentialId] by an account that exists, or null where none is: an account a
     * sign-up has not finished creating holds none a sign-in may use.
     */
    suspend fun findByCredentialIdOrNull(credentialId: ByteArray): Passkey? =
        passkeyRepository.findByCredentialIdAndSessionIdIsNull(credentialId)?.let(passkeyMapper::toPasskey)

    /**
     * The passkey identified by [passkeyId], or null where none is or its account is still being signed up: the id
     * comes from outside, and no caller of it is entitled to a passkey of an account that does not exist yet.
     */
    suspend fun findByIdOrNull(passkeyId: UUID): Passkey? =
        passkeyRepository.findByIdAndSessionIdIsNull(passkeyId)?.let(passkeyMapper::toPasskey)

    /**
     * Whether the passkey identified by [passkeyId] is still one the account [userId] holds.
     *
     * It is read under the account's [LockKey.User], held until the caller's transaction ends, so a removal either
     * committed before it and is seen, or waits for that transaction and finds what it wrote.
     */
    suspend fun isStored(userId: UUID, passkeyId: UUID): Boolean =
        lockManager.withLock(listOf(LockKey.User(userId))) {
            passkeyRepository.findByUserId(userId).any { it.id == passkeyId }
        }

    /**
     * The user handle every passkey of the account [userId] is registered with: the bytes of its id, which name
     * nobody outside this server.
     */
    fun userHandleOf(userId: UUID): ByteArray =
        ByteBuffer.allocate(USER_HANDLE_LENGTH)
            .putLong(userId.mostSignificantBits)
            .putLong(userId.leastSignificantBits)
            .array()

    /**
     * Verify [registration], made for [ceremony], and register the passkey it created as one of [user]'s. Return it,
     * or null where the registration does not verify: created for another domain or from an origin [ceremony] does
     * not accept, without user verification, with an algorithm outside [ALGORITHMS], answering another challenge, or
     * registering a credential an account already holds.
     *
     * A passkey of an account that exists is recorded as an Enable MFA Factors in the same transaction; one a sign-up
     * is still creating is recorded once the account it belongs to is.
     *
     * Throws the internal `passkey.disabled` where passkeys are not enabled.
     */
    @Transactional
    open suspend fun register(user: User, ceremony: PasskeyCeremony, registration: PasskeyRegistration): Passkey? {
        val config = passkeyConfigOrThrow()
        val attestedCredentialData = try {
            val request = RegistrationRequest(
                registration.attestationObject,
                registration.clientDataJson,
                registration.transports
            )
            val parameters = RegistrationParameters(
                toServerProperty(config, ceremony),
                PUBLIC_KEY_CREDENTIAL_PARAMETERS,
                true,
                true
            )
            webAuthnManager.verify(webAuthnManager.parse(request), parameters)
                .attestationObject
                ?.authenticatorData
                ?.attestedCredentialData
        } catch (_: WebAuthnException) {
            null
        } ?: return null

        val entity = PasskeyEntity(
            userId = user.id,
            credentialId = attestedCredentialData.credentialId,
            attestedCredentialData = attestedCredentialDataConverter.convert(attestedCredentialData),
            authenticatorAttachment = registration.attachment?.name,
            creationDate = LocalDateTime.now(),
            sessionId = user.sessionId
        )
        val saved = try {
            passkeyRepository.save(entity)
        } catch (failure: Exception) {
            if (failure.isRowAlreadyThere()) return null
            throw failure
        }
        val passkey = passkeyMapper.toPasskey(saved)
        if (saved.sessionId == null) {
            auditManager.recordMfaFactorEnabled(user.id, AuditAuthFactor.WEBAUTHN, passkey.credentialType)
        }
        return passkey
    }

    /**
     * Whether [assertion], made for [ceremony], is one [passkey] signed: answering the challenge of [ceremony], from an
     * origin it accepts, for the domain passkeys are created for, with user verification, and naming the account of
     * [passkey] where it names one.
     *
     * Throws the internal `passkey.disabled` where passkeys are not enabled.
     */
    fun verifyAssertion(passkey: Passkey, ceremony: PasskeyCeremony, assertion: PasskeyAssertion): Boolean {
        val config = passkeyConfigOrThrow()
        if (!assertion.credentialId.contentEquals(passkey.credentialId)) return false
        val userHandle = assertion.userHandle
        if (userHandle != null && !userHandle.contentEquals(userHandleOf(passkey.userId))) return false
        return try {
            val credentialRecord = CredentialRecordImpl(
                null,
                null,
                null,
                null,
                0,
                attestedCredentialDataConverter.convert(passkey.attestedCredentialData),
                null,
                null,
                null,
                null
            )
            val request = AuthenticationRequest(
                assertion.credentialId,
                assertion.userHandle,
                assertion.authenticatorData,
                assertion.clientDataJson,
                assertion.signature
            )
            val parameters = AuthenticationParameters(
                toServerProperty(config, ceremony),
                credentialRecord,
                null,
                true,
                true
            )
            webAuthnManager.verify(request, parameters)
            true
        } catch (_: WebAuthnException) {
            false
        }
    }

    /**
     * Remove [passkey], removed by [cause], revoke every grant whose account it proved, and record it as a Disable MFA
     * Factors.
     *
     * The removal, the revocation and the event recording it commit together, so that a passkey removed leaves no
     * grant it opened behind, and neither is recorded without the other. They are made under the account's
     * [LockKey.User], the lock an authorization completing reads the passkey it proved under, so a sign-in with it
     * either opened its grant before and has it revoked here, or finds the passkey gone and opens none.
     */
    @Transactional
    open suspend fun deletePasskey(passkey: Passkey, cause: AuditCause) {
        lockManager.withLock(listOf(LockKey.User(passkey.userId))) {
            passkeyRepository.deleteById(passkey.id)
            grantManager.revokeGrantsByPasskey(
                userId = passkey.userId,
                passkeyId = passkey.id,
                revokedAt = LocalDateTime.now(),
                revokedById = (cause as? AuditCause.Administrator)?.userId
            )
            auditManager.recordMfaFactorDisabled(
                passkey.userId, cause, AuditAuthFactor.WEBAUTHN, passkey.credentialType
            )
        }
    }

    private fun passkeyConfigOrThrow(): PasskeyConfig =
        passkeyConfigOrNull ?: throw internalBusinessExceptionOf("passkey.disabled")

    private fun toServerProperty(config: PasskeyConfig, ceremony: PasskeyCeremony): ServerProperty =
        ServerProperty(
            ceremony.origins.map(Origin::create).toSet(),
            config.rpId,
            DefaultChallenge(ceremony.challenge)
        )

    companion object {
        /**
         * The algorithms a passkey may be registered with, by their COSE identifier, in the order a registration offers
         * them: ES256, EdDSA and RS256, the ones platform authenticators register with.
         */
        val ALGORITHMS: List<Long> = listOf(
            COSEAlgorithmIdentifier.ES256.value,
            COSEAlgorithmIdentifier.EdDSA.value,
            COSEAlgorithmIdentifier.RS256.value
        )

        private val PUBLIC_KEY_CREDENTIAL_PARAMETERS = ALGORITHMS.map {
            PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.create(it))
        }

        private const val USER_HANDLE_LENGTH = 16
    }
}

/**
 * The kind of credential [this] passkey is, as a `credential-change` names it: a roaming one where it lives in an
 * authenticator the person carries apart from the device, and a platform one otherwise.
 */
val Passkey.credentialType: CredentialType
    get() = if (attachment == PasskeyAttachment.CROSS_PLATFORM) CredentialType.FIDO2_ROAMING
    else CredentialType.FIDO2_PLATFORM
