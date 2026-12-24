package com.sympauthy.business.flow

import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeRepository
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.flow.InteractiveFlowSessionSecurityContextRepository
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderRepository
import com.sympauthy.data.flow.step.confirm.InteractiveFlowSessionStepConfirmRepository
import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentRepository
import com.sympauthy.data.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentRepository
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetRepository
import com.sympauthy.data.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationRepository
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.validationcode.ValidationCodeRepository
import com.sympauthy.platform.lock.LeasedJob.CLEAN_EXPIRED_INTERACTIVE_FLOW_SESSIONS
import com.sympauthy.platform.telemetry.FlowMetrics
import com.sympauthy.platform.telemetry.JobMetrics
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Component in charge of cleaning expired interactive flow sessions, their attached records and direct
 * dependencies.
 *
 * The authorization code a session completed with is not one of them: it outlives the session, and
 * [com.sympauthy.business.grant.GrantCleaner] collects it.
 *
 * Neither is the account an expired session was signing up: deleting the session is what marks it
 * abandoned, and [com.sympauthy.business.user.ProvisionalAccountManager.deleteAbandoned] collects it
 * on a cron of its own, for the reasons `docs/design/provisional-user.md` gives.
 */
@Singleton
open class InteractiveFlowSessionCleaner(
    @Inject private val sessionRepository: InteractiveFlowSessionRepository,
    @Inject private val oauth2Repository: InteractiveFlowSessionTypeOAuth2AuthorizeRepository,
    @Inject private val providerRepository: InteractiveFlowSessionProviderRepository,
    @Inject private val confirmRepository: InteractiveFlowSessionStepConfirmRepository,
    @Inject private val consentRepository: InteractiveFlowSessionStepConsentRepository,
    @Inject private val reauthenticationRepository: InteractiveFlowSessionStepReauthenticationRepository,
    @Inject private val passwordResetRepository: InteractiveFlowSessionStepPasswordResetRepository,
    @Inject private val linkProviderRepository: InteractiveFlowSessionStepLinkProviderRepository,
    @Inject private val mfaEnrollmentRepository: InteractiveFlowSessionStepMfaEnrollmentRepository,
    @Inject private val passkeyChallengeRepository: InteractiveFlowSessionPasskeyChallengeRepository,
    @Inject private val securityContextRepository: InteractiveFlowSessionSecurityContextRepository,
    @Inject private val validationCodeRepository: ValidationCodeRepository,
    @Inject private val totpEnrollmentRepository: TotpEnrollmentRepository,
    @Inject private val flowMetrics: FlowMetrics,
    @Inject private val jobMetrics: JobMetrics
) {

    /**
     * Delete the expired sessions and what they hold, and record the sessions and validation codes deleted under
     * [CLEAN_EXPIRED_INTERACTIVE_FLOW_SESSIONS].
     *
     * The attached records and the sessions they belong to are deleted together, so a run failing partway — a
     * session delete refused by a row written against it after its records went — leaves every session it read
     * standing whole for the next run, rather than still in place with its records already gone.
     */
    @Transactional
    open suspend fun clean(): CleanResult = coroutineScope {
        val expiredSessions = sessionRepository.findExpired()
        val expiredSessionIds = expiredSessions.mapNotNull(InteractiveFlowSessionEntity::id)

        // Delete the direct dependencies (all FK to interactive_flow_sessions) before the sessions themselves.
        val deferredValidationCodesCount = async {
            validationCodeRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredOAuth2Count = async {
            oauth2Repository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredProviderCount = async {
            providerRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredConfirmCount = async {
            confirmRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredConsentCount = async {
            consentRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredReauthenticationCount = async {
            reauthenticationRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredPasswordResetCount = async {
            passwordResetRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredLinkProviderCount = async {
            linkProviderRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredMfaEnrollmentCount = async {
            mfaEnrollmentRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        val deferredPasskeyChallengeCount = async {
            passkeyChallengeRepository.deleteBySessionIdIn(expiredSessionIds)
        }
        // Only the enrollments never confirmed are still attached to a session: confirming one released it.
        val deferredTotpEnrollmentCount = async {
            totpEnrollmentRepository.deleteByEnrollingSessionIdIn(expiredSessionIds)
        }
        // Only the places of flows that never completed are still here, several per session where a session
        // was driven from several: a completed flow folded the one a credential was proven at into the
        // person's record and consumed every row in the same transaction.
        val deferredSecurityContextCount = async {
            securityContextRepository.deleteBySessionIdIn(expiredSessionIds)
        }

        val validationCodesCount = deferredValidationCodesCount.await()
        deferredOAuth2Count.await()
        deferredProviderCount.await()
        deferredConfirmCount.await()
        deferredConsentCount.await()
        deferredReauthenticationCount.await()
        deferredPasswordResetCount.await()
        deferredLinkProviderCount.await()
        deferredMfaEnrollmentCount.await()
        deferredPasskeyChallengeCount.await()
        deferredSecurityContextCount.await()
        deferredTotpEnrollmentCount.await()

        val sessionsCount = sessionRepository.deleteByIds(expiredSessionIds)
        expiredSessions.forEach(::recordIfUnfinished)
        val job = CLEAN_EXPIRED_INTERACTIVE_FLOW_SESSIONS.leaseName
        jobMetrics.recordDeletions(job, "interactive_flow_session", sessionsCount.toLong())
        jobMetrics.recordDeletions(job, "validation_code", validationCodesCount.toLong())

        CleanResult(
            sessionCount = sessionsCount,
            validationCodesCount = validationCodesCount,
        )
    }

    /**
     * Record the expired [session] on `sympauthy.flow.sessions.expired` if it expired unfinished, under the first
     * of its steps it had not finished. A session that completed, failed or was cancelled stays until it
     * expires too, and was recorded when it ended.
     */
    private fun recordIfUnfinished(session: InteractiveFlowSessionEntity) {
        if (session.completeDate != null || session.cancelDate != null || session.errorDate != null) return
        val stalledStep = session.steps.firstOrNull { it !in session.completedSteps }
        flowMetrics.recordExpired(
            flowType = session.flowType.lowercase(),
            stalledStep = stalledStep?.lowercase(),
            clientId = session.initiatingClientId
        )
    }

    data class CleanResult(
        val sessionCount: Int,
        val validationCodesCount: Int,
    )
}
