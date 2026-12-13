package com.sympauthy.business.flow

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.provider.InteractiveFlowSessionProviderManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.exception.LocalizedException
import com.sympauthy.exception.toOutcome
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.FlowMetrics
import com.sympauthy.platform.telemetry.Outcome
import com.sympauthy.platform.telemetry.nanosToSeconds
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * Manager in charge of the lifecycle of the flow-generic [InteractiveFlowSession].
 * It provides methods to:
 * - create a session.
 * - encode / verify the signed state that identifies a session.
 * - modify the session: user id, MFA, error, completion.
 *
 * Concern-specific state (the OAuth2 request, the third-party provider authorization) is handled by the
 * dedicated [OAuth2AuthorizeInteractiveFlowTypeManager] / [InteractiveFlowSessionProviderManager], which build
 * on top of this manager.
 *
 * Note: For separation of concerns, this manager does not handle any logic of the interactive flow itself.
 * Managers handling those logics are in the flow package.
 */
@Singleton
open class InteractiveFlowSessionManager(
    @Inject private val userManager: UserManager,
    @Inject private val jwtManager: JwtManager,
    @Inject private val sessionRepository: InteractiveFlowSessionRepository,
    @Inject private val sessionMapper: InteractiveFlowSessionMapper,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val flowMetrics: FlowMetrics,
    @Inject private val customSpanTracer: CustomSpanTracer
) {

    /**
     * Create a new [InteractiveFlowSession] for the end-user and save it in the database.
     *
     * The session is saved even if it is created in error (i.e. [error] is non-null), in which case a
     * [FailedInteractiveFlowSession] is returned.
     *
     * [flowType] is the type of flow the session runs, and [steps] the ones it starts with, in order.
     *
     * [initiatingClientId] names the client this session was started for, and is null where an administrator
     * started it or where nothing named a client. It takes no default: a session-creating path added later
     * should not compile until somebody has decided what its client is, and a default of null would make "no
     * client" the silent answer for every flow after this one. It is set here and never updated — see
     * [InteractiveFlowSession.initiatingClientId].
     *
     * [uiLocales] are the languages the start request named for the pages, already reduced to the well-formed
     * tags among them, and empty where it named none.
     *
     * This method is not transactional on its own so it can participate in the caller's transaction (e.g.
     * to persist an attached record atomically with the session).
     *
     * The session keeps the span of the request starting it, where that request is traced, for every later request
     * acting on it to link to.
     */
    suspend fun newSession(
        flowType: InteractiveFlowType,
        steps: List<InteractiveFlowStep>,
        initiatingClientId: String?,
        uiLocales: List<String> = emptyList(),
        flow: AuthorizationFlow? = null,
        handBack: InteractiveFlowHandBack? = null,
        error: BusinessException? = null
    ): InteractiveFlowSession {
        val now = LocalDateTime.now()
        val startedBy = customSpanTracer.requestSpanReferenceOrNull()
        val entity = InteractiveFlowSessionEntity(
            steps = steps.map(InteractiveFlowStep::name).toTypedArray(),
            flowType = flowType.name,
            initiatingClientId = initiatingClientId,
            flowId = flow?.id,
            sessionDate = now,
            expirationDate = now.plus(uncheckedAuthConfig.orThrow().interactiveFlow.expiration),

            redirectUri = handBack?.uri?.toString(),
            redirectType = handBack?.type?.name,
            returnState = handBack?.returnState,

            uiLocales = uiLocales.toTypedArray(),

            errorDate = error?.let { now },
            errorDetailsId = error?.detailsId,
            errorDescriptionId = error?.descriptionId,
            errorValues = error?.values,

            startedByTraceId = startedBy?.traceId,
            startedBySpanId = startedBy?.spanId,
        )
        sessionRepository.save(entity)
        entity.id?.let { customSpanTracer.markFlowSession(it, startedBy = null) }
        flowMetrics.recordStarted(
            flowType.metricName, initiatingClientId, error?.toOutcome() ?: Outcome.Success
        )

        return sessionMapper.toInteractiveFlowSession(entity)
    }

    suspend fun encodeState(session: InteractiveFlowSession): String {
        return jwtManager.create(STATE_KEY_NAME) {
            subject(session.id.toString())
        }
    }

    /**
     * Return a [SuccessVerifyEncodedStateResult] containing the [InteractiveFlowSession] that created the
     * [state] after verifying the [state] has not been tempered with.
     * Otherwise, return a [FailedVerifyEncodedStateResult] with the appropriate error details.
     *
     * Note: This method does not check the status of the [InteractiveFlowSession] in order to let the
     * caller decide how to handle a completed or failed session.
     *
     * The request is marked as acting on the session it found, and linked to the request that started it.
     */
    suspend fun verifyEncodedInternalState(state: String?): VerifyEncodedStateResult {
        if (state.isNullOrBlank()) {
            return FailedVerifyEncodedStateResult(
                detailsId = "auth.interactive_flow_session.validate.missing_state",
                descriptionId = "description.oauth2.invalid_state"
            )
        }
        val jwt = jwtManager.decodeAndVerifyOrNull(STATE_KEY_NAME, state) ?: return FailedVerifyEncodedStateResult(
            detailsId = "auth.interactive_flow_session.validate.wrong_signature",
            descriptionId = "description.oauth2.invalid_state"
        )
        val sessionId = try {
            UUID.fromString(jwt.subject)
        } catch (_: IllegalArgumentException) {
            return FailedVerifyEncodedStateResult(
                detailsId = "auth.interactive_flow_session.validate.invalid_subject",
                descriptionId = "description.oauth2.invalid_state"
            )
        }
        val session = sessionRepository.findById(sessionId)
            ?.let(sessionMapper::toInteractiveFlowSession)

        return if (session != null) {
            customSpanTracer.markFlowSession(session.id, session.startedBy)
            SuccessVerifyEncodedStateResult(session)
        } else {
            FailedVerifyEncodedStateResult(
                detailsId = "auth.interactive_flow_session.validate.missing_session",
                descriptionId = "description.oauth2.expired",
                values = mapOf("sessionId" to sessionId.toString())
            )
        }
    }

    /**
     * Associate the user that has been authenticated to its [InteractiveFlowSession].
     *
     * [signedUp] records whether the user was created (signed up) during this session, so a later step (e.g.
     * the MFA-step selection) can branch on sign-up vs sign-in.
     */
    suspend fun setAuthenticatedUserId(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        signedUp: Boolean = false
    ): OnGoingInteractiveFlowSession {
        val updated = sessionRepository.updateUserId(
            id = session.id,
            userId = userId,
            signedUp = signedUp,
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(
            userId = userId,
            signedUp = signedUp,
            version = session.version + 1
        )
    }

    /**
     * Records that the end-user has passed the MFA step for this [session].
     * Persists the mfaPassedDate and returns the updated session.
     */
    suspend fun setMfaPassed(
        session: OnGoingInteractiveFlowSession
    ): OnGoingInteractiveFlowSession {
        val mfaPassedDate = LocalDateTime.now()
        val updated = sessionRepository.updateMfaPassedDate(
            id = session.id,
            mfaPassedDate = mfaPassedDate,
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(mfaPassedDate = mfaPassedDate, version = session.version + 1)
    }

    /**
     * Record whether the browser the pages of [session] run in can use a passkey, as [passkeyUsable] says, and return
     * the session as it now stands: the one the write left, or, where another request ended the session first, the
     * one that request left, unchanged.
     *
     * Unlike every other write, it is not version-guarded and does not move the version: what the pages said of their
     * browser is no step of the session, so a request racing it is never failed by it, and the last one written is
     * kept.
     */
    suspend fun setPasskeyUsable(
        session: OnGoingInteractiveFlowSession,
        passkeyUsable: Boolean
    ): InteractiveFlowSession {
        val updated = sessionRepository.updatePasskeyUsable(id = session.id, passkeyUsable = passkeyUsable)
        if (updated == 0) return fetchByIdOrNull(session.id) ?: session
        return session.copy(passkeyUsable = passkeyUsable)
    }

    /**
     * Unset the account the [session] holds, with whether it was signed up in it and the second factor it passed
     * for it, and return the updated session.
     *
     * It writes nothing of the account itself: one the session signed up is the caller's to discard, after this, as
     * a provisional account named by a session cannot be.
     */
    suspend fun unsetAuthenticatedUserId(
        session: OnGoingInteractiveFlowSession
    ): OnGoingInteractiveFlowSession {
        val updated = sessionRepository.unsetUserId(id = session.id, expectedVersion = session.version)
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(
            userId = null,
            signedUp = false,
            mfaPassedDate = null,
            version = session.version + 1
        )
    }

    /**
     * Unset the second factor the [session] passed, and return the updated session.
     */
    suspend fun unsetMfaPassed(
        session: OnGoingInteractiveFlowSession
    ): OnGoingInteractiveFlowSession {
        val updated = sessionRepository.unsetMfaPassedDate(id = session.id, expectedVersion = session.version)
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(mfaPassedDate = null, version = session.version + 1)
    }

    /**
     * Record [step] as the one the end-user of [session] went back to, or none where [step] is null, and return
     * the updated session. The write is made even where the session already records [step], so that it is
     * version-guarded like any other action on the session.
     */
    suspend fun setReopenedStep(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep?
    ): OnGoingInteractiveFlowSession {
        val updated = sessionRepository.updateReopenedStep(
            id = session.id,
            reopenedStep = step?.name,
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(reopenedStep = step, version = session.version + 1)
    }

    /**
     * Record that the end-user of [session] submitted the page of [step], which it then no longer shows only
     * because they went back to it, and return the session as it now stands. Writes nothing where [session] does
     * not record [step] as the one they went back to.
     */
    suspend fun clearReopenedStep(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        if (session.reopenedStep != step) return session
        return setReopenedStep(session, null)
    }

    /**
     * Take [steps] out of the ordered step list of the [session], and out of the steps it records as completed,
     * persist both in one write, and return the updated session. Writes nothing where the session carries none of
     * them.
     */
    suspend fun removeSteps(
        session: OnGoingInteractiveFlowSession,
        steps: Collection<InteractiveFlowStep>
    ): OnGoingInteractiveFlowSession {
        if (session.steps.none { it in steps }) return session
        val remainingSteps = session.steps - steps.toSet()
        val remainingCompletedSteps = session.completedSteps - steps.toSet()
        val updated = sessionRepository.updateStepsAndCompletedSteps(
            id = session.id,
            steps = remainingSteps.map(InteractiveFlowStep::name).toTypedArray(),
            completedSteps = remainingCompletedSteps.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(
            steps = remainingSteps,
            completedSteps = remainingCompletedSteps,
            version = session.version + 1
        )
    }

    /**
     * Insert [step] into the ordered step list of the [session] immediately after [afterStep],
     * persist it, and return the updated session. Falls back to appending at the end when [afterStep] is
     * not present (which never happens for the engine's use — the resolving step is always in the list).
     */
    suspend fun insertStepAfter(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep,
        afterStep: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val inserted = session.withStepInsertedAfter(step, afterStep)
        val updated = sessionRepository.updateSteps(
            id = session.id,
            steps = inserted.steps.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return inserted.copy(version = session.version + 1)
    }

    /**
     * Insert [step] into the ordered step list of the [session] immediately after [afterStep], persist it, and
     * return the updated session — where [afterStep] is on the session and [step] is not. Otherwise, return
     * [session] as it is, writing nothing.
     *
     * The case for it is a page reached by a link from the page of [afterStep], whose submission records the step
     * it belongs to: the session carried no such step while the end-user was only looking at it.
     */
    suspend fun insertStepIfMissingAfter(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep,
        afterStep: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        if (afterStep !in session.steps || step in session.steps) return session
        return insertStepAfter(session, step, afterStep)
    }

    /**
     * Record that [session] passed its second factor on [methodStep], the step of a method reached from
     * [selectionStep], the choice of that method: [methodStep] is inserted after [selectionStep] as
     * [insertStepIfMissingAfter] inserts it, and the second factor is marked as passed where [session] has not passed
     * it already. Return the updated session.
     *
     * A second method enrolled from the second choice keeps the moment the first one passed the second factor.
     */
    suspend fun passMethodStep(
        session: OnGoingInteractiveFlowSession,
        methodStep: InteractiveFlowStep,
        selectionStep: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val withStep = insertStepIfMissingAfter(session, methodStep, selectionStep)
        return if (withStep.mfaPassed) withStep else setMfaPassed(withStep)
    }

    /**
     * Insert [steps], in the order given, into the ordered step list of the [session] immediately before
     * [beforeStep], persist it in one write, and return the updated session. Falls back to prepending them when
     * [beforeStep] is not present.
     *
     * The case for it is gates a page adds at the end-user's request, which must run before the step they stand in
     * front of rather than after whatever the session already carries.
     */
    suspend fun insertStepsBefore(
        session: OnGoingInteractiveFlowSession,
        steps: List<InteractiveFlowStep>,
        beforeStep: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val insertAt = session.steps.indexOf(beforeStep).coerceAtLeast(0)
        val updatedSteps = session.steps.toMutableList().apply { addAll(insertAt, steps) }.toList()
        val updated = sessionRepository.updateSteps(
            id = session.id,
            steps = updatedSteps.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(steps = updatedSteps, version = session.version + 1)
    }

    /**
     * Put [steps], in the order given, at the head of the ordered step list of the [session], persist it in one
     * write, and return the updated session.
     *
     * The case for it is gates that must run before anything the session already carries, a gate the end-user
     * asked for included, so that the first of them is the step driving the session.
     */
    suspend fun prependSteps(
        session: OnGoingInteractiveFlowSession,
        steps: List<InteractiveFlowStep>
    ): OnGoingInteractiveFlowSession {
        val prepended = steps + session.steps
        val updated = sessionRepository.updateSteps(
            id = session.id,
            steps = prepended.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return session.copy(steps = prepended, version = session.version + 1)
    }

    /**
     * Set and save the error if it is non-recoverable to prevent further usage of the [session].
     * Do nothing if the [error] is recoverable.
     *
     * The not-terminal guard and the error write are held together by the row lock the guard takes, so no other
     * write to the session lands between them: without it, a request reading the version the guard bumped could
     * complete the session in between, and have the unguarded error written over its completion. They are two
     * statements because `error_values` is serialized to JSON only through the derived
     * [InteractiveFlowSessionRepository.updateError], never as a raw query's parameter.
     */
    @Transactional
    open suspend fun markAsFailedIfNotRecoverable(
        session: OnGoingInteractiveFlowSession,
        error: LocalizedException
    ): InteractiveFlowSession {
        if (error.recoverable) return session

        val errorDate = LocalDateTime.now()
        // The guard bumps the version only while the session is still ongoing. This request has usually
        // advanced the version itself before failing, so a version compare-and-swap on the remembered
        // (now-stale) version would wrongly swallow the write and leave the session ongoing; guarding on
        // "not already terminal" fails it correctly. A session a concurrent request already
        // completed/cancelled/failed yields 0 rows here and is left untouched — we must not overwrite that
        // winner (and a concurrent conflict never reaches this method: it is diverted in the controller).
        if (sessionRepository.failIfOngoing(session.id) == 1) {
            sessionRepository.updateError(
                id = session.id,
                errorDate = errorDate,
                errorDetailsId = error.detailsId,
                errorDescriptionId = error.descriptionId,
                errorValues = error.values
            )
            recordEnded(session, errorDate, FlowMetrics.SessionEnding.FAILED, error.detailsId)
        }
        return FailedInteractiveFlowSession(
            id = session.id,
            steps = session.steps,
            flowType = session.flowType,
            initiatingClientId = session.initiatingClientId,
            uiLocales = session.uiLocales,
            flowId = session.flowId,
            errorDate = errorDate,
            errorDetailsId = error.detailsId,
            errorDescriptionId = error.descriptionId,
            errorValues = error.values,
            expirationDate = session.expirationDate,
            startedBy = session.startedBy,
            passkeyUsable = session.passkeyUsable,
            handBack = session.handBack
        )
    }

    /**
     * Mark the [session] as cancelled by the end-user, persist the cancellation date, and return the resulting
     * [CancelledInteractiveFlowSession].
     *
     * Throws the internal `auth.interactive_flow_session.cancel.missing_redirect` before writing anything where
     * [session] has no [InteractiveFlowSession.handBack]: a cancelled session hands the end-user back, and such
     * a session has nowhere to.
     */
    suspend fun markAsCancelled(
        session: OnGoingInteractiveFlowSession
    ): CancelledInteractiveFlowSession {
        val handBack = session.handBack
            ?: throw internalBusinessExceptionOf("auth.interactive_flow_session.cancel.missing_redirect")
        val cancelDate = LocalDateTime.now()
        val updated = sessionRepository.updateCancelDate(
            id = session.id,
            cancelDate = cancelDate,
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        recordEnded(session, cancelDate, FlowMetrics.SessionEnding.CANCELLED)
        return CancelledInteractiveFlowSession(
            id = session.id,
            steps = session.steps,
            flowType = session.flowType,
            initiatingClientId = session.initiatingClientId,
            uiLocales = session.uiLocales,
            flowId = session.flowId,
            expirationDate = session.expirationDate,
            startedBy = session.startedBy,
            passkeyUsable = session.passkeyUsable,
            handBack = handBack,
            userId = session.userId,
            cancelDate = cancelDate,
        )
    }

    /**
     * Record [step] as completed on the ongoing [session] as the engine hands off to the next step,
     * persist the updated completed-step list, and return the still-[OnGoingInteractiveFlowSession].
     *
     * This is pure progress bookkeeping: it never transitions the session to completed — that is
     * [markAsCompleted], run by the engine once every step has resolved, before the terminal effects are
     * applied.
     *
     * Marking an already-completed [step] writes nothing and answers [session] as it is. The engine marks
     * every resolved step on every advance, so a write there would be one two requests on the same session
     * always race for, and the one losing it would fail the session over a list neither of them changed.
     */
    suspend fun markStepAsCompleted(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val completed = session.withStepCompleted(step)
        if (completed === session) return session
        val updated = sessionRepository.updateCompletedSteps(
            id = session.id,
            completedSteps = completed.completedSteps.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return completed.copy(version = session.version + 1)
    }

    /**
     * Take [step] out of the steps the ongoing [session] records as completed, persist the updated list, and return
     * the still-[OnGoingInteractiveFlowSession]. Call it for a [step] the session records as completed.
     *
     * The engine walks every step on every advance, so a step it recorded as completed can need its page again: a
     * claim cleared from a later page leaves the claims step with something to ask. The step the session stands on
     * is then the one the record names as the first not completed, which is what the session's progress and its
     * expiry are read from.
     */
    suspend fun markStepAsIncomplete(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val incomplete = session.withStepIncomplete(step)
        val updated = sessionRepository.updateCompletedSteps(
            id = session.id,
            completedSteps = incomplete.completedSteps.map(InteractiveFlowStep::name).toTypedArray(),
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return incomplete.copy(version = session.version + 1)
    }

    /**
     * Record that the [session] started at its session date ended at [endDate] as [ending], failed with the
     * error code [errorType] if it failed.
     */
    fun recordEnded(
        session: InteractiveFlowSession,
        endDate: LocalDateTime,
        ending: FlowMetrics.SessionEnding,
        errorType: String? = null
    ) {
        val sessionDate = when (session) {
            is OnGoingInteractiveFlowSession -> session.sessionDate
            is CompletedInteractiveFlowSession -> session.sessionDate
            else -> return
        }
        flowMetrics.recordEnded(
            flowType = session.flowType.metricName,
            clientId = session.initiatingClientId,
            elapsedSeconds = Duration.between(sessionDate, endDate).toNanos().nanosToSeconds(),
            ending = ending,
            errorType = errorType
        )
    }

    /**
     * Transition the ongoing [session] to completed: persist the completion date and return the resulting
     * [CompletedInteractiveFlowSession].
     *
     * Call once every step the session carries has resolved (and been marked complete via
     * [markStepAsCompleted]), inside the transaction applying the terminal effects. The concern-specific
     * completion invariants (e.g. consent / grant for an OAuth2 session) are enforced by its type handler's
     * terminal effect, committed with this transition.
     */
    suspend fun markAsCompleted(
        session: OnGoingInteractiveFlowSession
    ): CompletedInteractiveFlowSession {
        val userId = session.userId ?: throw businessExceptionOf(
            "auth.interactive_flow_session.complete.missing_user"
        )
        val handBack = session.handBack
            ?: throw internalBusinessExceptionOf("auth.interactive_flow_session.complete.missing_redirect")
        val completeDate = LocalDateTime.now()
        val updated = sessionRepository.updateCompleteDate(
            id = session.id,
            completeDate = completeDate,
            expectedVersion = session.version
        )
        if (updated == 0) throw interactiveFlowSessionConcurrentModificationExceptionOf(session)
        return CompletedInteractiveFlowSession(
            id = session.id,
            steps = session.steps,
            flowType = session.flowType,
            initiatingClientId = session.initiatingClientId,
            uiLocales = session.uiLocales,
            flowId = session.flowId,
            expirationDate = session.expirationDate,
            startedBy = session.startedBy,
            passkeyUsable = session.passkeyUsable,
            handBack = handBack,
            sessionDate = session.sessionDate,
            userId = userId,
            signedUp = session.signedUp,
            completedSteps = session.completedSteps,
            mfaPassedDate = session.mfaPassedDate,
            completeDate = completeDate,
        )
    }

    /**
     * Return the [User] associated to the [session] or null if:
     * - there is no user associated to the ongoing [session].
     * - the [session] has failed.
     *
     * It answers the account this very session is signing up while that account is still provisional, which
     * [UserManager.findByIdOrNull] answers as none. See `docs/design/provisional-user.md`.
     *
     * Throws an unrecoverable [BusinessException] if the user id is corrupted and cannot be found in the
     * database anymore.
     */
    suspend fun getUserOrNull(session: InteractiveFlowSession): User? {
        return when (session) {
            is OnGoingInteractiveFlowSession -> userManager.findByIdInSessionOrNull(session.userId, session.id)
            is CompletedInteractiveFlowSession -> userManager.findByIdInSessionOrNull(session.userId, session.id)
            is CancelledInteractiveFlowSession -> userManager.findByIdInSessionOrNull(session.userId, session.id)
            is FailedInteractiveFlowSession -> null
        }
    }

    /**
     * Return the [User] associated to the [session] or throw an unrecoverable [BusinessException] if:
     * - there is no user associated to the ongoing [session].
     * - the [session] has failed.
     * - the user id is corrupted and cannot be found in the database anymore.
     */
    suspend fun getUser(
        session: InteractiveFlowSession
    ): User {
        return getUserOrNull(session) ?: throw businessExceptionOf(
            detailsId = "auth.interactive_flow_session.user.missing"
        )
    }

    /**
     * Re-read the [InteractiveFlowSession] with the given [id] from the database, or null if it no longer
     * exists. Unlike [verifyEncodedInternalState] this needs no signed state, so a caller holding a stale
     * in-memory session (e.g. after a concurrent-modification conflict) can refresh it to its current
     * persisted status and route by that.
     */
    suspend fun fetchByIdOrNull(id: UUID): InteractiveFlowSession? {
        return sessionRepository.findById(id)?.let(sessionMapper::toInteractiveFlowSession)
    }

    companion object {
        /**
         * Name of the cryptographic key used to sign the state.
         */
        const val STATE_KEY_NAME = "state"
    }
}

sealed class VerifyEncodedStateResult

class SuccessVerifyEncodedStateResult(
    val session: InteractiveFlowSession
) : VerifyEncodedStateResult()

class FailedVerifyEncodedStateResult(
    val detailsId: String,
    val descriptionId: String? = null,
    val values: Map<String, String> = emptyMap()
) : VerifyEncodedStateResult()

/**
 * What a step is recorded under on a span's `step` and a metric's `stalled_step`.
 */
internal val InteractiveFlowStep.metricName: String
    get() = name.lowercase()

/**
 * What a type is recorded under on a metric's `flow_type`.
 */
internal val InteractiveFlowType.metricName: String
    get() = name.lowercase()
