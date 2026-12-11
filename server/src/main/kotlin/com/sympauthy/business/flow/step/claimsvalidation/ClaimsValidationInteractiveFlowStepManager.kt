package com.sympauthy.business.flow.step.claimsvalidation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.user.User
import com.sympauthy.business.validationcode.ValidationCode
import com.sympauthy.business.validationcode.ValidationCodeManager
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.business.validationcode.ValidationCodeReason
import com.sympauthy.business.validationcode.ValidationCodeReason.EMAIL_CLAIM
import com.sympauthy.business.validationcode.ValidationCodeReason.PHONE_NUMBER_CLAIM
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager of the claim validation step: the codes sent to validate the claims collected during an interactive auth
 * flow, and the codes the end-user types back on the claim validation page.
 *
 * **It acts on nothing while the session's second factor is still to be passed.** A code goes to a value the account
 * holds, so a person holding an account's password, and not its second factor, neither has one sent to it nor
 * validates one; see `docs/design/interactive-flow.md`.
 */
@Singleton
class ClaimsValidationInteractiveFlowStepManager(
    @Inject private val claimManager: ClaimManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val validationCodeManager: ValidationCodeManager,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val lockManager: LockManager,
) {

    /**
     * List of all [ValidationCodeReason] why this manager can send validation code to the user.
     * The list also contains reasons which this authorization server is not able to send a validation code for.
     */
    val validationCodeReasons: List<ValidationCodeReason>
        get() = listOf(EMAIL_CLAIM, PHONE_NUMBER_CLAIM)

    /**
     * Return the claim validated by the [reason], null if the [reason] actually does not validate a claim.
     */
    fun getClaimValidatedBy(reason: ValidationCodeReason): EnabledClaim? {
        val claimId = when (reason) {
            EMAIL_CLAIM -> EMAIL_CLAIM.media.claim
            PHONE_NUMBER_CLAIM -> PHONE_NUMBER_CLAIM.media.claim
            else -> null
        }
        return claimId?.let(claimManager::findByIdOrNull)
    }

    /**
     * Return the list of reason why the authorization server must send validation code to the user.
     *
     * The list will only contain reason which this authorization server is able to send a validation code for.
     * ex. the authorization server cannot verify an email if there is no email sending solution configured.
     *
     * [collectedClaims] are the claims this interactive flow session collects, per
     * [ConsentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow] — both the identifier claims the
     * sign-up collected and what the claims step collects, read through the flow's own half of the ACL and
     * not a client's. A narrower list leaves a claim of this audience reading as unconfirmed.
     *
     * [audience] is the audience the flow is for. A reason is answered from the claim it validates, which is
     * read from configuration where every audience's claims live, while [collectedClaims] are one
     * audience's — so a reason naming another audience's claim would find nothing collected, read as
     * unconfirmed, and ask for a code this flow can neither send nor ever clear.
     */
    fun getReasonsToSendValidationCode(
        audience: Audience,
        collectedClaims: List<CollectedClaim>
    ): List<ValidationCodeReason> {
        return getUnfilteredReasonsToSendValidationCode(audience, collectedClaims)
            .filter { validationCodeManager.canSendValidationCodeForReason(it) }
    }

    /**
     * Return the media a claim among [collectedClaims] holding a value waits to be validated by, in a flow for
     * [audience], as [getReasonsToSendValidationCode] answers them, each once. None once nothing is left to validate.
     */
    internal suspend fun listMediaToValidate(
        audience: Audience,
        collectedClaims: List<CollectedClaim>
    ): List<ValidationCodeMedia> {
        return getReasonsToSendValidationCode(audience, collectedClaims)
            .map(ValidationCodeReason::media)
            .distinct()
    }

    /**
     * Return the list of reason why the authorization server must send validation code to the user.
     *
     * The list may contain [ValidationCodeReason] which this authorization server is not able to send a validation code
     * for.
     *
     * [collectedClaims] are the claims this interactive flow session collects. A reason naming a claim
     * outside [audience] is not this flow's to ask about.
     *
     * **A reason is a value this server can send a code to.** A claim no value was collected for, or one
     * whose value was cleared, is nothing to prove rather than something left unproven — this server cannot
     * assert it verified what it never sent, and there is no address to send to. A blank value is read as
     * none, as [ValidationCodeManager.getRecipientOrNull] reads it, though no write stores one. Whether such a
     * claim holds the flow up at all is `required`'s question, which
     * [ConsentAwareCollectedClaimManager.listMissingIdentifierAndRequiredClaimsInFlow] answers on the
     * same value this does.
     */
    internal fun getUnfilteredReasonsToSendValidationCode(
        audience: Audience,
        collectedClaims: List<CollectedClaim>
    ): List<ValidationCodeReason> {
        return validationCodeReasons.mapNotNull { reason ->
            getClaimValidatedBy(reason)
                ?.takeIf { it.belongsToAudience(audience.id) }
                ?.let { claim ->
                    val collected = collectedClaims.firstOrNull { it.claim.id == claim.id }
                    val blank = collected?.value?.toString().isNullOrBlank()
                    if (collected == null || blank || collected.verified == true) {
                        null
                    } else {
                        reason
                    }
                }
        }
    }

    /**
     * Send a [ValidationCode] to the [user] using the provided [media] if necessary.
     *
     * This method will:
     * - If the session's second factor is still to be passed, then this method sends nothing and returns null.
     * - If there is no claim that requires a validation, then this method returns null.
     * - If a [ValidationCode] has been previously sent to the value the claim holds, then this method does not send
     * a new code and return the latest generated [ValidationCode] (even if it is expired).
     * - If the latest [ValidationCode] sent through [media] went to another value and cannot be refreshed yet, then
     * this method does not send a new code and returns it, so the person asks for one at its resend date.
     * - Otherwise, send a validation code to the [user] using the provided [media] to validate claims collected by this
     * authorization server.
     *
     * A value written since the last code is sent one of its own, but no sooner than a resend would have been: the
     * pace is the session's and the media's whatever value the claim holds, or writing a value and asking for the
     * step in a loop would mail any address as fast as the loop runs.
     *
     * The claims are the audience's, the one the session's authorization is for, read through the flow's own
     * half of the ACL, per [ConsentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow], so the code
     * goes to the value the flow collected. Why the flow's audience decides is `docs/design/claims.md`.
     *
     * The code sent earlier is read under the session's [LockKey.InteractiveFlowSession], held until the code this
     * sends is committed, so two requests for the step that overlap are serialised: without it each finds no code,
     * each sends its own, and either one validates the claim. The claims are read under it too, so the code goes to
     * the value the claim holds once the wait is over, rather than to one written over meanwhile.
     */
    suspend fun getOrSendValidationCode(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia
    ): ValidationCode? {
        if (mfaManager.isMfaPending(session)) return null
        return lockManager.withLock(listOf(LockKey.InteractiveFlowSession(session.id))) {
            getOrSendValidationCodeLocked(session, user, media)
        }
    }

    private suspend fun getOrSendValidationCodeLocked(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia
    ): ValidationCode? {
        val oauth2 = authorizationManager.fetchOAuth2(session)
        val client = authorizationManager.getClient(oauth2)
        val audience = client.audience
        val collectedClaims = consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
            userId = user.id,
            client = client,
            consentedScopes = oauth2.consentedScopes ?: emptyList()
        )

        val reasons = getReasonsToSendValidationCode(
            audience = audience,
            collectedClaims = collectedClaims
        ).filter { it.media == media }
        if (reasons.isEmpty()) return null
        // A reason is only ever found for a claim holding a value.
        val recipient = validationCodeManager.getRecipientOrNull(media, collectedClaims) ?: return null

        val codes = validationCodeManager.findCodeSentByMediaDuringSession(
            session = session,
            media = media,
            includesExpired = true
        )
        return validationCodeManager.getLatestCodeOrNull(codes, recipient, validationCodeReasons)
            ?: validationCodeManager.getLatestCodeOrNull(codes, recipient = null, validationCodeReasons)
                ?.takeUnless(validationCodeManager::canBeRefreshed)
            ?: validationCodeManager.queueRequiredValidationCodes(
                user = user,
                session = session,
                reasons = reasons,
                collectedClaims = collectedClaims
            ).firstOrNull()
    }

    /**
     * Resend the codes that were previously sent to this [user] during the [session].
     * Return the list of codes that have been resent.
     *
     * For a code to be resent using a given media, all previous code sent using this media must have passed
     * their [ValidationCode.resendDate]. A null [ValidationCode.resendDate] correspond to a never expiring code.
     *
     * The code it refreshes is the latest sent through [media], whatever value it went to, and the new one goes to
     * the value the claim holds now: the resend date paces the media, as [getOrSendValidationCode] does.
     *
     * The claims it resends against are the ones [getOrSendValidationCode] sent against, and it asks the same
     * question of them: both halves of the step answer from one set and one rule, rather than the send
     * narrowing and the resend not. A medium with nothing left to prove resends nothing — without that, a
     * value cleared between the send and the resend reaches
     * [ValidationCodeMediaSender][com.sympauthy.business.validationcode.ValidationCodeMediaSender]
     * with no address on it.
     *
     * Nothing is resent, and no code answered, while the session's second factor is still to be passed.
     *
     * The code it refreshes is read under the session's [LockKey.InteractiveFlowSession], the key
     * [getOrSendValidationCode] sends under, held until the new code is committed: two resends that overlap would
     * otherwise each find the code still due for a refresh and send one each, and a resend overlapping the step
     * would send beside the code the step sends.
     */
    suspend fun resendValidationCode(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia
    ): ResendResult {
        if (mfaManager.isMfaPending(session)) return ResendResult(resent = false, validationCode = null)
        return lockManager.withLock(listOf(LockKey.InteractiveFlowSession(session.id))) {
            resendValidationCodeLocked(session, user, media)
        }
    }

    private suspend fun resendValidationCodeLocked(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia
    ): ResendResult {
        val existingCode = validationCodeManager.findLatestCodeSentByMediaDuringSession(
            session = session,
            media = media,
            recipient = null,
            reasons = validationCodeReasons,
            includesExpired = true,
        )
        if (existingCode == null || !validationCodeManager.canBeRefreshed(existingCode)) {
            return ResendResult(
                resent = false,
                validationCode = existingCode,
            )
        }

        val oauth2 = authorizationManager.fetchOAuth2(session)
        val client = authorizationManager.getClient(oauth2)
        val audience = client.audience
        val collectedClaims = consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
            userId = user.id,
            client = client,
            consentedScopes = oauth2.consentedScopes ?: emptyList()
        )
        val hasReasonForMedia = getReasonsToSendValidationCode(audience, collectedClaims)
            .any { it.media == media }
        if (!hasReasonForMedia) {
            return ResendResult(resent = false, validationCode = existingCode)
        }

        val result = validationCodeManager.refreshAndQueueValidationCode(
            user = user,
            session = session,
            collectedClaims = collectedClaims,
            validationCode = existingCode,
        )
        return ResendResult(
            resent = result.refreshed,
            validationCode = result.validationCode,
        )
    }

    /**
     * Validate the claims of [user] a code sent through [media] during [session] was sent for, with the [code] the
     * end-user typed.
     *
     * Throws the recoverable `flow.claim_validation.invalid_code` where [code] matches no code sent through [media]
     * during [session], or one sent to a value the claim no longer holds, and `flow.claim_validation.expired_code`
     * where it matches one that has expired. Nothing is checked, nor validated, while the session's second factor is
     * still to be passed: that is no attempt.
     */
    suspend fun validateClaimsByCode(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia,
        code: String
    ) {
        if (mfaManager.isMfaPending(session)) return
        checkCode(session, user, media, code)
    }

    private suspend fun checkCode(
        session: OnGoingInteractiveFlowSession,
        user: User,
        media: ValidationCodeMedia,
        code: String
    ) = authenticationMetrics.recordValidationCodeCheck(media.name.lowercase(), Throwable::toOutcome) {
        val validationCodes = findCodesSentDuringSession(
            session = session,
            media = media
        )

        val matchingValidationCode = validationCodes.firstOrNull { it.code == code }
        if (matchingValidationCode == null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.claim_validation.invalid_code",
                descriptionId = "description.flow.claim_validation.invalid_code"
            )
        }
        if (matchingValidationCode.expired) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.claim_validation.expired_code",
                descriptionId = "description.flow.claim_validation.expired_code"
            )
        }

        val claims = matchingValidationCode.reasons.mapNotNull(this::getClaimValidatedBy)
        val verified = collectedClaimManager.markClaimsVerified(
            user = user,
            claims = claims,
            value = matchingValidationCode.recipient
        )
        // A code proves the value it reached, so one sent to a value the claim no longer holds proves nothing.
        if (!verified) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.claim_validation.invalid_code",
                descriptionId = "description.flow.claim_validation.invalid_code"
            )
        }
    }

    /**
     * Return the code we have sent to the user to validate a claim during the [session].
     * If a [media] is provided, it will only return codes send using this [media].
     *
     * This method ignores return codes that have been sent for other reason like resetting user password, etc.
     */
    internal suspend fun findCodesSentDuringSession(
        session: InteractiveFlowSession,
        media: ValidationCodeMedia? = null,
    ): List<ValidationCode> {
        val codes = validationCodeManager.findCodeForReasonsDuringSession(
            session = session,
            reasons = validationCodeReasons,
            includesExpired = true
        )
        return if (media != null) {
            codes.filter { it.media == media }
        } else {
            codes
        }
    }

    data class ResendResult(
        /**
         * True if a new [ValidationCode] has been generated and sent to the user.
         */
        val resent: Boolean,
        /**
         * The new [ValidationCode] generated and sent to the user if [resent] is true.
         * Otherwise, the previous [ValidationCode] sent to the user if it exists.
         */
        val validationCode: ValidationCode?
    )
}
