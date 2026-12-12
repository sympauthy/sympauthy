package com.sympauthy.business.mfa

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.mfa.TotpManager.Companion.CLOCK_SKEW_STEPS
import com.sympauthy.business.sharedsignals.CredentialType
import com.sympauthy.business.user.User
import com.sympauthy.data.mfa.TotpEnrollmentEntity
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.random.RandomGenerator
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.time.LocalDateTime
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Singleton
open class TotpManager(
    @Inject private val randomGenerator: RandomGenerator,
    @Inject private val totpEnrollmentRepository: TotpEnrollmentRepository,
    @Inject private val totpEnrollmentMapper: TotpEnrollmentMapper,
    @Inject private val lockManager: LockManager,
    @Inject private val auditManager: AuditManager
) {

    companion object {
        /**
         * TOTP secret length: 20 bytes (160 bits) as recommended by RFC 4226.
         */
        const val SECRET_LENGTH_IN_BYTES = 20

        /**
         * TOTP time step: 30 seconds as defined by RFC 6238.
         */
        const val TIME_STEP_SECONDS = 30L

        /**
         * Number of digits in a TOTP code.
         */
        const val CODE_DIGITS = 6

        /**
         * Number of time steps to accept on each side of the current step to accommodate clock skew.
         */
        const val CLOCK_SKEW_STEPS = 1

        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        private const val CODE_MODULO = 1_000_000 // 10^CODE_DIGITS
    }

    /**
     * Returns the TOTP enrollment of the given [user] waiting to be confirmed in the interactive flow [session],
     * initiating one with a new secret when the session has none.
     *
     * An enrollment waiting for confirmation is returned as it is rather than replaced: its secret may already be
     * loaded into an authenticator, and a new one would make every code that authenticator shows fail. It is read
     * and initiated under the account's [LockKey.User], so two requests of one session arriving together initiate
     * one enrollment rather than one each.
     */
    suspend fun getOrInitiatePendingEnrollment(user: User, session: OnGoingInteractiveFlowSession): TotpEnrollment =
        lockManager.withLock(listOf(LockKey.User(user.id))) {
            findPendingEnrollmentOrNull(user, session) ?: initiateEnrollment(user, session)
        }

    private suspend fun initiateEnrollment(user: User, session: OnGoingInteractiveFlowSession): TotpEnrollment {
        val entity = TotpEnrollmentEntity(
            userId = user.id,
            secret = randomGenerator.generate(SECRET_LENGTH_IN_BYTES),
            creationDate = LocalDateTime.now(),
            confirmedDate = null,
            enrollingSessionId = session.id,
            sessionId = user.sessionId
        )
        return totpEnrollmentMapper.toTotpEnrollment(totpEnrollmentRepository.save(entity))
    }

    /**
     * Confirms the [enrollment] by validating the [code] entered by the user, and deletes every other enrollment
     * the user has waiting for confirmation, in whichever interactive flow session.
     * Returns the updated [TotpEnrollment] on success, or null if the code is invalid.
     *
     * The enrollment is confirmed and the others deleted under the account's [LockKey.User], so an enrollment
     * another session initiates is either deleted here or initiated after the account holds a confirmed one.
     *
     * An enrollment of a committed account is recorded as an Enable MFA Factors in the same transaction; one a
     * sign-up is still writing is recorded once the account it belongs to is created.
     */
    suspend fun confirmEnrollment(enrollment: TotpEnrollment, code: String): TotpEnrollment? {
        if (!isCodeValid(enrollment.secret, code)) return null
        return lockManager.withLock(listOf(LockKey.User(enrollment.userId))) {
            totpEnrollmentRepository.confirm(enrollment.id, LocalDateTime.now())
            totpEnrollmentRepository.deleteByUserIdAndConfirmedDateIsNull(enrollment.userId)
            val confirmed = totpEnrollmentRepository.findById(enrollment.id)
            if (confirmed != null && confirmed.sessionId == null) {
                auditManager.recordMfaFactorEnabled(enrollment.userId, AuditAuthFactor.OTP, CredentialType.APP)
            }
            confirmed?.let(totpEnrollmentMapper::toTotpEnrollment)
        }
    }

    /**
     * Returns true if [code] is valid against any confirmed TOTP enrollment for the given [user].
     */
    suspend fun isCodeValidForUser(user: User, code: String): Boolean {
        return totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(user.id)
            .any { isCodeValid(it.secret, code) }
    }

    /**
     * Returns the TOTP enrollment of the given [user] waiting to be confirmed in the interactive flow [session], or
     * null if the session has none.
     */
    suspend fun findPendingEnrollmentOrNull(user: User, session: OnGoingInteractiveFlowSession): TotpEnrollment? {
        return totpEnrollmentRepository.findByUserIdAndEnrollingSessionId(user.id, session.id)
            .firstOrNull()
            ?.let(totpEnrollmentMapper::toTotpEnrollment)
    }

    /**
     * Returns all confirmed TOTP enrollments for the given [userId].
     */
    suspend fun findConfirmedEnrollments(userId: UUID): List<TotpEnrollment> {
        return totpEnrollmentRepository.findByUserIdAndConfirmedDateIsNotNull(userId)
            .map(totpEnrollmentMapper::toTotpEnrollment)
    }

    /**
     * Returns true if [user] has at least one confirmed TOTP enrollment (i.e. the account is MFA-enrolled).
     */
    suspend fun isEnrolled(user: User): Boolean {
        return totpEnrollmentRepository.existsByUserIdAndConfirmedDateIsNotNull(user.id)
    }

    /**
     * The MFA methods the account [userId] holds a confirmed enrollment of, read without loading any
     * enrollment's secret.
     */
    suspend fun findEnrolledMethodTypes(userId: UUID): List<MfaMethodType> {
        return if (totpEnrollmentRepository.existsByUserIdAndConfirmedDateIsNotNull(userId)) {
            listOf(MfaMethodType.TOTP)
        } else {
            emptyList()
        }
    }

    /**
     * The accounts among [userIds] holding a confirmed enrollment, read without loading any enrollment's secret.
     */
    suspend fun findEnrolledUserIds(userIds: Collection<UUID>): Set<UUID> {
        if (userIds.isEmpty()) return emptySet()
        return totpEnrollmentRepository.findConfirmedUserIdsByUserIdIn(userIds).toSet()
    }

    /**
     * Returns the confirmed TOTP enrollment with the given [enrollmentId], or null if not found or not confirmed.
     *
     * The only reader here keyed by the enrollment rather than by the user it belongs to, so it is the only
     * one that has to exclude an enrollment a sign-up has not finished: the id it is handed comes from
     * outside, and no caller of it is entitled to a second factor of an account that does not exist yet.
     */
    suspend fun findConfirmedEnrollmentOrNull(enrollmentId: UUID): TotpEnrollment? {
        return totpEnrollmentRepository.findByIdAndSessionIdIsNull(enrollmentId)
            ?.takeIf { it.confirmedDate != null }
            ?.let(totpEnrollmentMapper::toTotpEnrollment)
    }

    /**
     * Deletes the given TOTP [enrollment], removed by [cause], and records it as a Disable MFA Factors.
     *
     * The deletion and the event recording it commit together, so neither is kept without the other.
     */
    @Transactional
    open suspend fun deleteEnrollment(enrollment: TotpEnrollment, cause: AuditCause) {
        totpEnrollmentRepository.deleteById(enrollment.id)
        auditManager.recordMfaFactorDisabled(enrollment.userId, cause, AuditAuthFactor.OTP, CredentialType.APP)
    }

    /**
     * Builds a standard otpauth:// URI ready for QR code generation.
     *
     * The [issuer] is the name of the service (e.g. the configured application name or domain).
     * The [account] is the user identifier shown in the authenticator app (e.g. the user's email).
     */
    fun buildOtpauthUri(issuer: String, account: String, secret: ByteArray): String {
        val label = "${URLEncoder.encode(issuer, UTF_8)}:${URLEncoder.encode(account, UTF_8)}"
        return "otpauth://totp/$label?secret=${encodeSecretToBase32(secret)}&issuer=${URLEncoder.encode(issuer, UTF_8)}"
    }

    /**
     * Encodes [secret] bytes to a Base32 string (RFC 4648) for display to the user.
     */
    fun encodeSecretToBase32(secret: ByteArray): String {
        val result = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in secret) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                result.append(BASE32_ALPHABET[(buffer shr bitsLeft) and 0x1f])
            }
        }
        if (bitsLeft > 0) {
            result.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1f])
        }
        while (result.length % 8 != 0) {
            result.append('=')
        }
        return result.toString()
    }

    /**
     * Returns true if [code] is valid for [secret] at the current time,
     * allowing [CLOCK_SKEW_STEPS] time steps of tolerance in both directions.
     */
    internal fun isCodeValid(secret: ByteArray, code: String): Boolean {
        val currentStep = System.currentTimeMillis() / 1000 / TIME_STEP_SECONDS
        return (-CLOCK_SKEW_STEPS..CLOCK_SKEW_STEPS).any { delta ->
            generateCode(secret, currentStep + delta) == code
        }
    }

    /**
     * Generates the TOTP code for the given [secret] and time [step] using HMAC-SHA1 (RFC 6238 / RFC 4226).
     */
    internal fun generateCode(secret: ByteArray, step: Long): String {
        val msg = ByteBuffer.allocate(8).putLong(step).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val hash = mac.doFinal(msg)

        // Dynamic truncation (RFC 4226 §5.4)
        val offset = hash[hash.size - 1].toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff)

        return (binary % CODE_MODULO).toString().padStart(CODE_DIGITS, '0')
    }
}
