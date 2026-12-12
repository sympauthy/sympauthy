package com.sympauthy.business.flow.passkey

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.MfaAccountLabelResolver
import com.sympauthy.business.mfa.Passkey
import com.sympauthy.business.mfa.PasskeyAssertion
import com.sympauthy.business.mfa.PasskeyCeremony
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.PasskeyRegistration
import com.sympauthy.business.user.User
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeEntity
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeRepository
import com.sympauthy.platform.isRowAlreadyThere
import com.sympauthy.platform.random.RandomGenerator
import com.sympauthy.platform.toOrigin
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.time.LocalDateTime

/**
 * Manager of the WebAuthn ceremonies an interactive flow session goes through: the challenge the session issued, the
 * options a page hands the browser to create or use a passkey, and the verification of what the browser answers.
 *
 * **A challenge belongs to the session that issued it.** It is issued on the first page that needs one and answered
 * again on every load, a reload and a second tab included, until a ceremony with it verifies or the session ends: a
 * new one on every load would refuse the passkey a first tab was about to use, with nothing saying why. One challenge
 * serves every ceremony of the session, since what the browser signs says whether it registered or authenticated.
 *
 * **A ceremony is accepted only from the pages of the configured flow serving the session**, a narrower set than the
 * flow surface accepts calls from.
 */
@Singleton
open class InteractiveFlowSessionPasskeyManager(
    @Inject private val challengeRepository: InteractiveFlowSessionPasskeyChallengeRepository,
    @Inject private val passkeyManager: PasskeyManager,
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val labelResolver: MfaAccountLabelResolver,
    @Inject private val randomGenerator: RandomGenerator
) {

    /**
     * Whether passkeys are enabled: offered, and accepted.
     */
    val enabled: Boolean
        get() = passkeyManager.enabled

    /**
     * Throw the recoverable `flow.passkey.disabled` unless passkeys are enabled.
     */
    fun checkEnabled() {
        if (!enabled) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.passkey.disabled",
                descriptionId = "description.flow.passkey.disabled"
            )
        }
    }

    /**
     * What a page hands the browser for it to ask for one of [passkeys] in [session], or for any passkey the browser
     * holds for this server where [passkeys] is null.
     *
     * Issues the session's challenge where it has none yet. Throws an internal exception where passkeys are not
     * enabled.
     */
    suspend fun getRequestOptions(
        session: OnGoingInteractiveFlowSession,
        passkeys: List<Passkey>?
    ): PasskeyRequestOptions =
        PasskeyRequestOptions(
            challenge = getOrIssueChallenge(session),
            rpId = getRpId(),
            allowedCredentialIds = passkeys?.map(Passkey::credentialId)
        )

    /**
     * What a page hands the browser for it to create a passkey of [user] in [session]: named for this server and for
     * the account as their TOTP authenticator would name them, discoverable, unlocked by user verification, and none
     * of the passkeys [user] already holds.
     *
     * Issues the session's challenge where it has none yet. Throws an internal exception where passkeys are not
     * enabled.
     */
    suspend fun getCreationOptions(session: OnGoingInteractiveFlowSession, user: User): PasskeyCreationOptions =
        PasskeyCreationOptions(
            challenge = getOrIssueChallenge(session),
            rpId = getRpId(),
            rpName = labelResolver.resolveIssuer(),
            userHandle = passkeyManager.userHandleOf(user.id),
            userName = labelResolver.resolveAccount(user),
            algorithms = PasskeyManager.ALGORITHMS,
            excludedCredentialIds = passkeyManager.findByUserId(user.id).map(Passkey::credentialId)
        )

    /**
     * Register the passkey [registration] created in [session] as one of [user]'s, and return it, or null where it does
     * not verify against the session's challenge, as [PasskeyManager.register] verifies it. The challenge is consumed
     * once a passkey is registered.
     *
     * Throws the recoverable `flow.passkey.enrollment.invalid` where another ceremony consumed the challenge while this
     * one verified. The passkey is stored and the challenge consumed in one transaction, so that refusal rolls the
     * passkey back with what its registration recorded.
     */
    @Transactional
    open suspend fun register(
        session: OnGoingInteractiveFlowSession,
        user: User,
        registration: PasskeyRegistration
    ): Passkey? {
        val ceremony = getCeremonyOrNull(session) ?: return null
        val passkey = passkeyManager.register(user, ceremony, registration) ?: return null
        if (challengeRepository.deleteBySessionIdAndChallenge(session.id, ceremony.challenge) == 0) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.passkey.enrollment.invalid",
                descriptionId = "description.flow.passkey.enrollment.invalid"
            )
        }
        return passkey
    }

    /**
     * Whether [passkey] signed [assertion] against the session's challenge, as [PasskeyManager.verifyAssertion]
     * verifies it. The challenge is consumed once an assertion verifies, and an assertion is refused where another
     * ceremony consumed it first.
     */
    suspend fun verifyAssertion(
        session: OnGoingInteractiveFlowSession,
        passkey: Passkey,
        assertion: PasskeyAssertion
    ): Boolean {
        val ceremony = getCeremonyOrNull(session) ?: return false
        if (!passkeyManager.verifyAssertion(passkey, ceremony, assertion)) return false
        return challengeRepository.deleteBySessionIdAndChallenge(session.id, ceremony.challenge) > 0
    }

    /**
     * The challenge [session] issued, issuing one where it has none. Two requests of one session issuing one together
     * both answer the one that was written first.
     */
    private suspend fun getOrIssueChallenge(session: InteractiveFlowSession): ByteArray {
        challengeRepository.findBySessionId(session.id)?.let { return it.challenge }
        val entity = InteractiveFlowSessionPasskeyChallengeEntity(
            sessionId = session.id,
            challenge = randomGenerator.generate(CHALLENGE_LENGTH_IN_BYTES),
            creationDate = LocalDateTime.now()
        )
        return try {
            challengeRepository.save(entity).challenge
        } catch (failure: Exception) {
            if (!failure.isRowAlreadyThere()) throw failure
            challengeRepository.findBySessionId(session.id)?.challenge ?: throw failure
        }
    }

    /**
     * The ceremony [session] may answer: the challenge it issued, from the pages of the configured flow serving it.
     * Null where it issued none.
     */
    private suspend fun getCeremonyOrNull(session: InteractiveFlowSession): PasskeyCeremony? {
        val challenge = challengeRepository.findBySessionId(session.id)?.challenge ?: return null
        val flow = authorizationFlowManager.findInteractiveFlowById(session.flowId)
        return PasskeyCeremony(
            challenge = challenge,
            origins = flow.pageUris.map(URI::toOrigin).toSet()
        )
    }

    private fun getRpId(): String = passkeyManager.passkeyConfigOrNull?.rpId
        ?: throw internalBusinessExceptionOf("passkey.disabled")

    private companion object {
        /**
         * 32 bytes, twice the 16 the WebAuthn specification asks a challenge to hold at least.
         */
        const val CHALLENGE_LENGTH_IN_BYTES = 32
    }
}

/**
 * What a page hands the browser for it to ask for a passkey: the [challenge] to sign, the domain [rpId] passkeys are
 * created for, and the [allowedCredentialIds] of the passkeys it may use, null where any passkey the browser holds for
 * this server may be.
 */
class PasskeyRequestOptions(
    val challenge: ByteArray,
    val rpId: String,
    val allowedCredentialIds: List<ByteArray>?
)

/**
 * What a page hands the browser for it to create a passkey: the [challenge] to sign, this server as the domain [rpId]
 * and the name [rpName], the account as the [userHandle] the authenticator keeps and the [userName] it shows, the
 * [algorithms] a passkey may be created with, by their COSE identifier, and the [excludedCredentialIds] of the
 * passkeys the account already holds.
 */
class PasskeyCreationOptions(
    val challenge: ByteArray,
    val rpId: String,
    val rpName: String,
    val userHandle: ByteArray,
    val userName: String,
    val algorithms: List<Long>,
    val excludedCredentialIds: List<ByteArray>
)
