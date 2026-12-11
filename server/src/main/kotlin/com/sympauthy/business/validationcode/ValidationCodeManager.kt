package com.sympauthy.business.validationcode

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.user.User
import com.sympauthy.data.validationcode.ValidationCodeRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime

@Singleton
open class ValidationCodeManager(
    @Inject private val validationCodeGenerator: ValidationCodeGenerator,
    @Inject private val validationCodeRepository: ValidationCodeRepository,
    @Inject private val senders: List<ValidationCodeMediaSender>,
    @Inject private val validationCodeMapper: ValidationCodeMapper
) {

    /**
     * Number of digits a validation code is drawn with, as `advanced.validation-code.length` configures it.
     */
    val validationCodeLength: Int
        get() = validationCodeGenerator.validationCodeLength

    /**
     * Return the list of existing [ValidationCode] generated during the [session] for one of the
     * provided [reasons].
     */
    suspend fun findCodeForReasonsDuringSession(
        session: InteractiveFlowSession,
        reasons: List<ValidationCodeReason>,
        includesExpired: Boolean = false
    ): List<ValidationCode> {
        var sequence = validationCodeRepository
            .findBySessionId(sessionId = session.id)
            .asSequence()
            .map(validationCodeMapper::toValidationCode)
            .filter { entity ->
                entity.reasons.any { reasons.contains(it) }
            }
        if (!includesExpired) {
            sequence = sequence.filterNot(ValidationCode::expired)
        }
        return sequence.toList()
    }

    /**
     * Return the list of [ValidationCode] generated during the [session] and sent using the provided
     * [media].
     */
    suspend fun findCodeSentByMediaDuringSession(
        session: InteractiveFlowSession,
        media: ValidationCodeMedia,
        includesExpired: Boolean = false
    ): List<ValidationCode> {
        var sequence = validationCodeRepository
            .findBySessionIdAndMedia(
                sessionId = session.id,
                media = media.name
            )
            .asSequence()
            .map(validationCodeMapper::toValidationCode)
        if (!includesExpired) {
            sequence = sequence.filterNot(ValidationCode::expired)
        }
        return sequence.toList()
    }

    /**
     * Return the latest [ValidationCode] generated during the [session], sent using the provided [media] to the
     * [recipient], or to any value where it is null, for one of the provided [reasons].
     *
     * A session sends codes through one media for more than one purpose, and to more than one account: a reset
     * sends its own to whichever account it was asked for. A code sent for another reason says nothing of whether
     * one was sent for these, and a code sent to another value says nothing of whether one reached this one.
     */
    internal suspend fun findLatestCodeSentByMediaDuringSession(
        session: InteractiveFlowSession,
        media: ValidationCodeMedia,
        recipient: String?,
        reasons: List<ValidationCodeReason>,
        includesExpired: Boolean = false
    ): ValidationCode? {
        val codes = findCodeSentByMediaDuringSession(
            session = session,
            media = media,
            includesExpired = includesExpired
        )
        return getLatestCodeOrNull(codes, recipient, reasons)
    }

    /**
     * Return the latest of [codes] sent to the [recipient], or to any value where it is null, for one of the
     * provided [reasons], as [findLatestCodeSentByMediaDuringSession] answers it, for a caller asking more than one
     * of those questions of the codes it read once.
     */
    fun getLatestCodeOrNull(
        codes: List<ValidationCode>,
        recipient: String?,
        reasons: List<ValidationCodeReason>
    ): ValidationCode? {
        return codes
            .filter { code -> recipient == null || code.recipient == recipient }
            .filter { code -> code.reasons.any(reasons::contains) }
            .maxByOrNull(ValidationCode::creationDate)
    }

    /**
     * Return the value of [collectedClaims] a code sent through [media] goes to, or null where its claim holds none.
     */
    fun getRecipientOrNull(
        media: ValidationCodeMedia,
        collectedClaims: List<CollectedClaim>
    ): String? {
        return collectedClaims.firstOrNull { it.claim.id == media.claim }
            ?.value
            ?.toString()
            ?.takeIf(String::isNotBlank)
    }

    /**
     * Return true if this authorization server can send validation code to the end-user for the provided [reason].
     * False otherwise.
     */
    fun canSendValidationCodeForReason(reason: ValidationCodeReason): Boolean {
        return senders.any { it.media == reason.media && it.enabled }
    }

    /**
     * Queue the sending of [ValidationCode] of the provided [reasons].
     * If multiple reasons shares the same [ValidationCodeMedia], we will send only one code for those reasons.
     *
     * The codes, one per media, and the messages carrying them are stored in one commit, so a failure storing one
     * leaves none of them. The flow reads a stored code as sent, and would otherwise hold the person to a code
     * stored before the failure, which no mail carries, until they asked for another past its resend date; and a
     * message written before the failure would carry a code the server never stored.
     */
    @Transactional
    open suspend fun queueRequiredValidationCodes(
        user: User,
        session: OnGoingInteractiveFlowSession,
        collectedClaims: List<CollectedClaim>,
        reasons: List<ValidationCodeReason>
    ): List<ValidationCode> {
        require(user.id == session.userId) {
            "The user (${user.id}) does not match the one in the session (${session.userId})."
        }
        require(collectedClaims.all { it.userId == user.id }) {
            "One of the collectedClaims does not have a matching user (${user.id})."
        }

        val reasonsByMediaMap = reasons.groupBy(ValidationCodeReason::media)

        val senderByMediaMap = getSenderByMediaMap(
            medias = reasonsByMediaMap.keys,
            collectedClaims = collectedClaims
        )

        val codes = reasonsByMediaMap.map { (media, reasons) ->
            validationCodeGenerator.generateValidationCode(
                user = user,
                media = media,
                recipient = senderByMediaMap[media]!!.recipient, // !! because it should never happen.
                reasons = reasons,
                session = session
            )
        }

        codes.forEach {
            senderByMediaMap[it.media]!!.sender.sendValidationCode(
                user = user,
                validationCode = it
            )
        }

        return codes
    }

    /**
     * Queue the sending of a new [ValidationCode] to refresh the provided [validationCode].
     * The [RefreshResult] will contain the newly generated [ValidationCode].
     *
     * If the [validationCode] cannot be refreshed according to [canBeRefreshed] rules, then this method
     * will not generate and send a new [ValidationCode]. The [RefreshResult] will contain the provided
     * [validationCode].
     *
     * The new code and the message carrying it are stored in one commit, so a person is never sent a code the
     * server did not store, and a code is never stored with no message on its way.
     */
    @Transactional
    open suspend fun refreshAndQueueValidationCode(
        user: User,
        session: OnGoingInteractiveFlowSession,
        collectedClaims: List<CollectedClaim>,
        validationCode: ValidationCode
    ): RefreshResult {
        require(validationCode.sessionId == session.id) {
            "The session (${session.id}) does not match the one in the validationCode (${validationCode.sessionId})."
        }
        require(user.id == session.userId) {
            "The user (${user.id}) does not match the one in the session (${session.userId})."
        }
        require(collectedClaims.all { it.userId == user.id }) {
            "One of the collectedClaims does not have a matching user (${user.id})."
        }

        if (!canBeRefreshed(validationCode)) {
            return RefreshResult(
                refreshed = false,
                validationCode = validationCode,
            )
        }

        val sender = getSenderByMediaMap(
            medias = setOf(validationCode.media),
            collectedClaims = collectedClaims
        ).getValue(validationCode.media)

        // To the value the claim holds now, which a value written since the code was sent makes another one.
        val newValidationCode = validationCodeGenerator.generateValidationCode(
            user = user,
            media = validationCode.media,
            recipient = sender.recipient,
            reasons = validationCode.reasons,
            session = session
        )
        sender.sender.sendValidationCode(
            user = user,
            validationCode = newValidationCode
        )
        return RefreshResult(
            refreshed = true,
            validationCode = newValidationCode,
        )
    }

    /**
     * Return true if on a demand to refresh of the validation code, this server should generate a new validation code
     * or keep the provided [validationCode].
     */
    fun canBeRefreshed(validationCode: ValidationCode): Boolean {
        return validationCode.expired || validationCode.resendDate?.isBefore(LocalDateTime.now()) == true
    }

    /**
     * Return, for each of the [medias], the sender enabled for it and the value of [collectedClaims] it sends to.
     *
     * Throws `validationcode.missing_sender` where no sender is enabled for a media, and
     * `validationcode.missing_claim` where the claim a media sends to holds no value.
     */
    internal fun getSenderByMediaMap(
        medias: Set<ValidationCodeMedia>,
        collectedClaims: List<CollectedClaim>
    ): Map<ValidationCodeMedia, SenderRecipientTuple> {
        return medias.associateWith { media ->
            val sender = senders.firstOrNull { it.media == media && it.enabled }
                ?: throw businessExceptionOf(
                    detailsId = "validationcode.missing_sender",
                    values = arrayOf("media" to media.name)
                )
            val recipient = getRecipientOrNull(media, collectedClaims)
                ?: throw businessExceptionOf(
                    detailsId = "validationcode.missing_claim",
                    values = arrayOf(
                        "media" to media.name,
                        "claim" to media.claim
                    )
                )
            SenderRecipientTuple(
                media = media,
                sender = sender,
                recipient = recipient
            )
        }
    }

    /**
     * Delete existing validation codes.
     */
    suspend fun revokeValidationCodes(codes: List<ValidationCode>) {
        codes.mapNotNull(ValidationCode::id)
            .let { validationCodeRepository.deleteByIds(it) }
    }

    internal data class SenderRecipientTuple(
        val media: ValidationCodeMedia,
        val sender: ValidationCodeMediaSender,
        val recipient: String
    )

    data class RefreshResult(
        /**
         * True if a new [ValidationCode] has been generated and sent to the user.
         */
        val refreshed: Boolean,
        /**
         * The new [ValidationCode] generated and sent to the user if [refreshed] is true.
         * Otherwise,the [ValidationCode] provided to the [refreshAndQueueValidationCode] method.
         */
        val validationCode: ValidationCode
    )
}
