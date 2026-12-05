package com.sympauthy.api.util

import com.sympauthy.api.errorhandler.LocalizedExceptionHandler
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.AuthorizationFlowManager
import com.sympauthy.business.flow.manager.FailedVerifyEncodedStateResult
import com.sympauthy.business.flow.manager.InteractiveFlowBackManager
import com.sympauthy.business.flow.manager.InteractiveFlowEngine
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.manager.SuccessVerifyEncodedStateResult
import com.sympauthy.business.flow.manager.VerifyEncodedStateResult
import com.sympauthy.business.flow.model.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowStepResult
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedBack
import com.sympauthy.business.flow.model.interactiveFlowSessionAlreadyCompletedExceptionOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.model.User
import com.sympauthy.exception.LocalizedException
import com.sympauthy.platform.monitoring.model.Outcome
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import io.micronaut.http.HttpStatus
import io.micronaut.security.authentication.Authentication
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Utility class for controller providing APIs for interactive auth flows.
 *
 * It provides utility methods for controller to retrieve the following:
 * - the [OnGoingInteractiveFlowSession] associated to the state in the [Authentication].
 * - the [User] associated to the [OnGoingInteractiveFlowSession].
 * - the [InteractiveFlow] associated to the [OnGoingInteractiveFlowSession].
 *
 * **It is also where a request against a session is recorded as having been seen.** Every flow handler
 * comes through here to resolve one, and every controller that starts one comes through
 * [observeStartedSession] — which is what makes one place enough: a step added later is observed by having
 * been written the ordinary way. The [ObservedRequest] is threaded in from the controller that bound it
 * rather than reached back for, which `docs/design/security-context.md` refuses.
 */
@Singleton
class InteractiveAuthFlowSessionControllerUtil(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val backManager: InteractiveFlowBackManager,
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val customSpanTracer: CustomSpanTracer,
    @Inject private val exceptionHandler: LocalizedExceptionHandler
) {

    /**
     * Resolve the current [InteractiveFlowStepPage] of the [session] (running any completion transition), then map
     * it to the [URI] where the end-user must be redirected within the [flow].
     */
    private suspend fun redirectToCurrentStep(
        session: InteractiveFlowSession,
        flow: InteractiveFlow
    ): URI {
        val (steppedSession, page) = advance(session)
        return pageUriMapper.toRedirectUri(steppedSession, flow, page)
    }

    /**
     * Resolve the current [InteractiveFlowStepPage] of the [session], running any completion transition.
     *
     * A [LocalizedException] moving the flow forward is handled as one thrown by the work before it, because
     * completing the session is the last part of that work: a promotion finding an identifier taken fails the
     * session, and a completion that lost to a concurrent request is routed by the session that request left.
     */
    private suspend fun advance(session: InteractiveFlowSession): InteractiveFlowStepResult {
        return try {
            engine.advance(session)
        } catch (e: LocalizedException) {
            engine.advance(handleException(session, e))
        }
    }

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the [state].
     * Then run and return the result of the [run] function.
     */
    suspend fun <Resource> fetchOnGoingSessionThenRun(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> Resource
    ): Resource {
        val session = fetchSessionAndObserveRequest(state, observedRequest)
        val flow = authorizationFlowManager.findInteractiveFlowById(session.flowId)
        val onGoingSession = (session as? OnGoingInteractiveFlowSession) ?: throw httpExceptionOf(
            status = HttpStatus.BAD_REQUEST,
            detailsId = "ctrl.flow.not_ongoing",
            descriptionId = "description.ctrl.flow.not_ongoing",
        )
        return run(onGoingSession, flow)
    }

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the [state].
     * Then run and return the result of the [run] function.
     */
    suspend fun <Resource> fetchOnGoingSessionWithUserThenRun(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> Resource
    ): Resource {
        return fetchOnGoingSessionThenRun(state, observedRequest) { onGoingSession, flow ->
            val user = sessionManager.getUser(onGoingSession)
            run(onGoingSession, flow, user)
        }
    }

    /**
     * What [fetchOnGoingSessionWithUserThenRun] does, for a [run] whose work branches on the step currently driving
     * the session: it is handed where the session stands, read once before it and without advancing anything, or null
     * where every step has resolved.
     */
    suspend fun <Resource> fetchOnGoingSessionWithUserAndCurrentStepThenRun(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep?) -> Resource
    ): Resource = fetchOnGoingSessionWithUserThenRun(state, observedRequest) { session, flow, user ->
        run(session, flow, user, engine.currentStepOrNull(session))
    }

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the [state].
     * Then run and return the result of:
     * - [mapRedirectUriToResource] if the end-user is expected to be redirected to a different step.
     * - [mapResultToResource] if the end-user is expected to perform an action to complete the step.
     *
     * If the operation is only meant to redirect the end-user to a different step, the [mapResultToResource] parameter
     * may be set to null.
     *
     * It expects the [run] to either return a value if the [User] is expected to perform an action to complete the step
     * or return null if the [User] is expected to be redirected to a different step.
     *
     * [LocalizedException] thrown by the [run] function will be caught and handled differently:
     * - if recoverable, the [LocalizedException] will be simply thrown to be handled by the exception handler.
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> Result?,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
        mapResultToResource: (suspend (Result) -> FlowResource)? = null
    ): FlowResource {
        val session = fetchSessionAndObserveRequest(state, observedRequest)
        val onGoingSession = session as? OnGoingInteractiveFlowSession

        val flow = try {
            authorizationFlowManager.findInteractiveFlowById(session.flowId)
        } catch (_: BusinessException) {
            // Redirect to the error page of the default flow since the information on the exact flow is missing.
            val redirectUri = pageUriMapper.getErrorUri(
                session = session,
                flow = authorizationFlowManager.getDefaultInteractiveFlow(),
            )
            return mapRedirectUriToResource(redirectUri)
        }

        val (runResult, runException) = if (onGoingSession != null) {
            try {
                run(onGoingSession, flow) to null
            } catch (e: LocalizedException) {
                null to e
            }
        } else {
            null to null
        }

        val afterExceptionHandlingSession = handleException(
            session = session,
            exception = runException
        )

        return if (runResult != null && mapResultToResource != null) {
            mapResultToResource(runResult)
        } else {
            val redirectUri = redirectToCurrentStep(afterExceptionHandlingSession, flow)
            mapRedirectUriToResource(redirectUri)
        }
    }

    /**
     * What [fetchOnGoingSessionThenRunAndRedirect] does, for a [run] whose work branches on the step currently
     * driving the session: it is handed where the session stands, read once before it and without advancing
     * anything, or null where every step has resolved.
     *
     * A failure reading it is handled as one [run] threw.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionWithCurrentStepThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) -> Result?,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
        mapResultToResource: (suspend (Result) -> FlowResource)? = null
    ): FlowResource = fetchOnGoingSessionThenRunAndRedirect(
        state = state,
        observedRequest = observedRequest,
        run = { session, flow -> run(session, flow, engine.currentStepOrNull(session)) },
        mapRedirectUriToResource = mapRedirectUriToResource,
        mapResultToResource = mapResultToResource
    )

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession], [InteractiveFlow] and [User] associated to the
     * [state]. Then run and return the result of:
     * - [mapResultToResource] if the [User] is expected to perform an action to complete the step.
     * - [mapRedirectUriToResource] if the [User] is expected to be redirected to a different step.
     *
     * If the operation is only meant to redirect the end-user to a different step, the [mapResultToResource] parameter
     * may be set to null.
     *
     * It expects the [run] to either return a value if the [User] is expected to perform an action to complete the step
     * or return null if the [User] is expected to be redirected to a different step.
     *
     * [LocalizedException] thrown by the [run] function will be caught and handled differently:
     * - if recoverable, the [LocalizedException] will be simply thrown to be handled by the exception handler.
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionWithUserThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> Result?,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
        mapResultToResource: (suspend (Result) -> FlowResource)? = null,
    ): FlowResource {
        val session = fetchSessionAndObserveRequest(state, observedRequest)
        val flow = try {
            authorizationFlowManager.findInteractiveFlowById(session.flowId)
        } catch (_: BusinessException) {
            // Redirect to the error page of the default flow since the information on the exact flow is missing.
            val redirectUri = pageUriMapper.getErrorUri(
                session = session,
                flow = authorizationFlowManager.getDefaultInteractiveFlow(),
            )
            return mapRedirectUriToResource(redirectUri)
        }

        val onGoingSession = session as? OnGoingInteractiveFlowSession
        val (runResult, runException) = if (onGoingSession != null) {
            try {
                // A session with no user to read runs nothing, and the engine redirects the end-user to the step
                // that provides one: ex. the claims validation step reached before signing in.
                sessionManager.getUserOrNull(onGoingSession)?.let { run(onGoingSession, flow, it) } to null
            } catch (e: LocalizedException) {
                null to e
            }
        } else {
            null to null
        }

        val afterExceptionHandlingSession = handleException(
            session = session,
            exception = runException
        )

        return if (runResult != null && mapResultToResource != null) {
            mapResultToResource(runResult)
        } else {
            val redirectUri = redirectToCurrentStep(afterExceptionHandlingSession, flow)
            mapRedirectUriToResource(redirectUri)
        }
    }

    /**
     * What [fetchOnGoingSessionWithUserThenRunAndRedirect] does, for a [run] whose work branches on the step currently
     * driving the session: it is handed where the session stands, read once before it and without advancing
     * anything, or null where every step has resolved.
     *
     * A failure reading it is handled as one [run] threw.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionWithUserAndCurrentStepThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep?) -> Result?,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
        mapResultToResource: (suspend (Result) -> FlowResource)? = null,
    ): FlowResource = fetchOnGoingSessionWithUserThenRunAndRedirect(
        state = state,
        observedRequest = observedRequest,
        run = { session, flow, user -> run(session, flow, user, engine.currentStepOrNull(session)) },
        mapRedirectUriToResource = mapRedirectUriToResource,
        mapResultToResource = mapResultToResource
    )

    /**
     * Call the [update] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the
     * [state]. Return the result of [mapRedirectUriToResource] containing the URI where the end-user must be redirected
     * to continue the authorization flow.
     *
     * [LocalizedException] thrown by the [update] function will be caught and handled differently:
     * - if recoverable, the [LocalizedException] will be presented as BAD_REQUEST with
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     *
     * [update] applies what the end-user submitted to complete the current step of the authorization flow
     * (ex. the login and password they signed in with), and answers the session that resulted.
     */
    suspend fun <FlowResource> fetchOnGoingSessionThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource {
        val session = fetchSessionAndObserveRequest(state, observedRequest)

        val flow = try {
            authorizationFlowManager.findInteractiveFlowById(session.flowId)
        } catch (_: BusinessException) {
            // Redirect to the error page of the default flow since the information on the exact flow is missing.
            val redirectUri = pageUriMapper.getErrorUri(
                session = session,
                flow = authorizationFlowManager.getDefaultInteractiveFlow(),
            )
            return mapRedirectUriToResource(redirectUri)
        }

        var afterUpdateSession = session
        val onGoingSession = session as? OnGoingInteractiveFlowSession

        val updateException = if (onGoingSession != null) {
            try {
                afterUpdateSession = update(onGoingSession, flow)
                null
            } catch (e: LocalizedException) {
                e
            }
        } else null

        val afterExceptionHandlingSession = handleException(
            session = afterUpdateSession,
            exception = updateException
        )

        val redirectUri = redirectToCurrentStep(afterExceptionHandlingSession, flow)
        return mapRedirectUriToResource(redirectUri)
    }

    /**
     * What [fetchOnGoingSessionThenUpdateAndRedirect] does, for an [update] whose work branches on the step
     * currently driving the session: it is handed where the session stands, read once before it and without
     * advancing anything, or null where every step has resolved.
     *
     * A failure reading it is handled as one [update] threw.
     */
    suspend fun <FlowResource> fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) ->
        InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource = fetchOnGoingSessionThenUpdateAndRedirect(
        state = state,
        observedRequest = observedRequest,
        update = { session, flow -> update(session, flow, engine.currentStepOrNull(session)) },
        mapRedirectUriToResource = mapRedirectUriToResource
    )

    /**
     * Call the [update] function with the [OnGoingInteractiveFlowSession], [InteractiveFlow] and [User] associated to
     * the [state]. Return the result of [mapRedirectUriToResource] containing the URI where the end-user must be
     * redirected to continue the authorization flow.
     *
     * [LocalizedException] thrown by the [update] function will be caught and handled differently:
     * - if recoverable, the [LocalizedException] will be presented as BAD_REQUEST with
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     *
     * [update] applies what the end-user submitted to complete the current step of the authorization flow
     * (ex. the login and password they signed in with), and answers the session that resulted.
     */
    suspend fun <FlowResource> fetchOnGoingSessionWithUserThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource {
        val session = fetchSessionAndObserveRequest(state, observedRequest)

        val flow = try {
            authorizationFlowManager.findInteractiveFlowById(session.flowId)
        } catch (_: BusinessException) {
            // Redirect to the error page of the default flow since the information on the exact flow is missing.
            val redirectUri = pageUriMapper.getErrorUri(
                session = session,
                flow = authorizationFlowManager.getDefaultInteractiveFlow(),
            )
            return mapRedirectUriToResource(redirectUri)
        }

        var afterUpdateSession = session
        val onGoingSession = session as? OnGoingInteractiveFlowSession
        val updateException = if (onGoingSession != null) {
            try {
                // A session with no user to read updates nothing, and the engine redirects the end-user to the
                // step that provides one: ex. the claims validation step reached before signing in.
                sessionManager.getUserOrNull(onGoingSession)?.let { user ->
                    afterUpdateSession = update(onGoingSession, flow, user)
                }
                null
            } catch (e: LocalizedException) {
                e
            }
        } else null

        val afterExceptionHandlingSession = handleException(
            session = afterUpdateSession,
            exception = updateException
        )

        val redirectUri = redirectToCurrentStep(afterExceptionHandlingSession, flow)
        return mapRedirectUriToResource(redirectUri)
    }

    /**
     * Return the `back_url` of the page of [from] drawn for [session], standing where [current] says, carrying [state]
     * as it was received, or null where the page offers no back: a back from it would not be honoured, or would find
     * no step to lead to, as [InteractiveFlowBackManager.prepareBack] answers.
     */
    suspend fun getBackUrlOrNull(
        session: OnGoingInteractiveFlowSession,
        current: InteractiveFlowCurrentStep?,
        state: String?,
        from: InteractiveFlowStep
    ): String? {
        if (backManager.prepareBack(session, current, from) == PreparedBack.None) return null
        return pageUriMapper.getBackUri(session, state, from).toString()
    }

    /**
     * Resolve the session associated to the [state] for the error page, and return the result of:
     * - [mapFailureToResource] with the failure it ended on and the session, where it is over and its step
     *   leads to the error page, or with the refusal and null, where [state] verifies to no session.
     * - [mapRedirectUriToResource] with where the end-user must be redirected instead, where it does not.
     *
     * **The error page is the one handler that answers a failure rather than redirecting to it**, so this is
     * where it differs from the other entry points, and only there: a [state] that verifies to no session is
     * answered rather than thrown, and a step leading to the error page is answered with its failure rather
     * than a redirect back to the page asking. A session that has not failed is otherwise resolved as anywhere
     * else — where the request came from is recorded, and a failure moving it forward fails it.
     *
     * So is a flow no longer configured. The other entry points send its session to the default flow's error
     * page, which is this one: here it fails the session, so the failure is the session's to say from then on.
     */
    suspend fun <FlowResource> fetchSessionThenAnswerFailureOrRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        mapFailureToResource: suspend (BusinessException, InteractiveFlowSession?) -> FlowResource,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource {
        val session = when (val verifyResult = verifyStateAndObserveRequest(state, observedRequest)) {
            is SuccessVerifyEncodedStateResult -> verifyResult.session
            is FailedVerifyEncodedStateResult -> return mapFailureToResource(
                failureOf(verifyResult.detailsId, verifyResult.descriptionId, verifyResult.values),
                null
            )
        }

        // An ongoing session's flow is resolved before the engine is asked, since asking may complete it. One
        // that is over is told so without it, so a flow no longer configured stops only its redirect.
        var resolvedSession = session
        val flow = if (session is OnGoingInteractiveFlowSession) {
            try {
                authorizationFlowManager.findInteractiveFlowById(session.flowId)
            } catch (e: BusinessException) {
                resolvedSession = handleException(session, e)
                null
            }
        } else null

        val (steppedSession, page) = advance(resolvedSession)
        return when {
            page == InteractiveFlowStepPage.AlreadyCompleted ->
                mapFailureToResource(interactiveFlowSessionAlreadyCompletedExceptionOf(), steppedSession)

            steppedSession is FailedInteractiveFlowSession -> mapFailureToResource(
                failureOf(
                    detailsId = steppedSession.errorDetailsId,
                    descriptionId = steppedSession.errorDescriptionId,
                    values = steppedSession.errorValues.orEmpty()
                ),
                steppedSession
            )

            else -> {
                val redirectFlow = flow ?: authorizationFlowManager.findInteractiveFlowById(steppedSession.flowId)
                mapRedirectUriToResource(pageUriMapper.toRedirectUri(steppedSession, redirectFlow, page))
            }
        }
    }

    /**
     * Return the session associated to the [state], whatever it has become, or null where the [state] resolves
     * to none. Unlike the other entry points, nothing is advanced, failed or refused: the caller only reads what
     * the session was started with. Where the request came from is recorded as anywhere else.
     */
    suspend fun fetchSessionOrNull(
        state: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession? {
        return when (val verifyResult = verifyStateAndObserveRequest(state, observedRequest)) {
            is SuccessVerifyEncodedStateResult -> verifyResult.session
            is FailedVerifyEncodedStateResult -> null
        }
    }

    /**
     * Resolve the session associated to the [state], end it as cancelled where it is still running, and return
     * the [URI] the end-user leaving it is sent to — where [InteractiveFlowStepPageUriMapper.getLeaveUriOrNull] sends
     * them from where the session now stands.
     *
     * A session already over keeps its outcome, and the end-user is only sent away. One that offers no way out —
     * it has nowhere to hand the end-user back to, or it is an authorization that has already completed — is
     * left as it is, and the end-user is sent where it stands instead: its current step, or its error page. A
     * [state] that resolves to no session is carried to the default flow's error page, for that page to answer
     * the refusal.
     *
     * A failure ending the session is handled as any other step's: one that lost to a concurrent request is
     * routed by the session that request left, and any other fails the session, which is then left as failed.
     */
    suspend fun fetchSessionThenLeave(
        state: String?,
        observedRequest: ObservedRequest
    ): URI {
        val session = when (val verifyResult = verifyStateAndObserveRequest(state, observedRequest)) {
            is SuccessVerifyEncodedStateResult -> verifyResult.session
            is FailedVerifyEncodedStateResult -> return pageUriMapper.getErrorUri(
                state = state.orEmpty(),
                flow = authorizationFlowManager.getDefaultInteractiveFlow()
            )
        }

        val leftSession = if (session is OnGoingInteractiveFlowSession && session.handBack != null) {
            try {
                sessionManager.markAsCancelled(session)
            } catch (e: LocalizedException) {
                handleException(session, e)
            }
        } else session

        pageUriMapper.getLeaveUriOrNull(leftSession)?.let { return it }
        val flow = try {
            authorizationFlowManager.findInteractiveFlowById(leftSession.flowId)
        } catch (_: BusinessException) {
            authorizationFlowManager.getDefaultInteractiveFlow()
        }
        // A link that cannot leave changes nothing: a running session is shown the step it stands on, and never
        // advanced into its completion.
        return when (leftSession) {
            is OnGoingInteractiveFlowSession -> engine.currentStepOrNull(leftSession)
                ?.let { pageUriMapper.toRedirectUri(leftSession, flow, it.page) }
                ?: pageUriMapper.getErrorUri(leftSession, flow)
            else -> redirectToCurrentStep(leftSession, flow)
        }
    }

    /**
     * The non-recoverable failure named by [detailsId] and [descriptionId], carrying the [values] both of its
     * messages interpolate.
     *
     * Stated once rather than at every branch that reaches it: a failure carries the values its messages
     * name, and a branch rebuilding the exception on its own is a branch that can be written without them.
     */
    private fun failureOf(
        detailsId: String,
        descriptionId: String?,
        values: Map<String, String>
    ) = BusinessException(
        recoverable = false,
        detailsId = detailsId,
        descriptionId = descriptionId,
        values = values
    )

    /**
     * Record that the just-created [session] was started from [observedRequest].
     *
     * **For the controller that created it, rather than for the manager that wrote it.** A session is
     * written in a transaction of its own, and recording must never fail a flow: a statement that failed
     * inside that transaction would abort it on PostgreSQL and take the creation down with it.
     *
     * Call it before the engine is asked what comes next, so a session that resolves immediately is folded
     * with the place it was started from rather than after it.
     */
    suspend fun observeStartedSession(session: InteractiveFlowSession, observedRequest: ObservedRequest) {
        userSecurityContextManager.observe(session.id, observedRequest)
    }

    /**
     * Record [session] as driven from [observedRequest], where it is still a session a request can drive:
     * one that has reached a terminal state or has expired is not recorded against, for the reasons
     * `docs/design/security-context.md` gives. A session created already failed is recorded by the entry
     * point that created it, through [observeStartedSession].
     */
    private suspend fun observeIfStillDrivable(
        session: InteractiveFlowSession,
        observedRequest: ObservedRequest
    ) {
        if (session !is OnGoingInteractiveFlowSession || session.expired) {
            return
        }
        userSecurityContextManager.observe(session.id, observedRequest)
    }

    /**
     * Fetches and validates the interactive flow session associated with the given [state], and records
     * that it was driven from [observedRequest].
     *
     * If the state is valid and corresponds to a session, the associated [InteractiveFlowSession] is
     * returned. Otherwise, an exception is thrown to indicate an error during the validation process.
     *
     * The recording happens here rather than at each entry point above, because it is the one thing every
     * one of them does — and after the state has verified, so a request naming no session writes nothing.
     */
    internal suspend fun fetchSessionAndObserveRequest(
        state: String?,
        observedRequest: ObservedRequest
    ): InteractiveFlowSession {
        return when (val verifyResult = verifyStateAndObserveRequest(state, observedRequest)) {
            is SuccessVerifyEncodedStateResult -> verifyResult.session
            is FailedVerifyEncodedStateResult -> {
                // We cannot redirect the user to a proper error page, we throw to let the error handler still
                // respond with an error but without a redirect uri.
                throw LocalizedHttpException(
                    status = HttpStatus.BAD_REQUEST,
                    recoverable = false,
                    detailsId = verifyResult.detailsId,
                    descriptionId = verifyResult.descriptionId,
                    values = verifyResult.values,
                )
            }
        }
    }

    /**
     * Verify the [state], and record that the session it names was driven from [observedRequest] — after it
     * has verified, so a request naming no session writes nothing.
     *
     * Traced as the check of the state, so that the session's read and the record's write read apart from the
     * route's own work. A state refused is `refused`, typed by the code it was refused with, and a failure the
     * check could not answer ends it as an error.
     */
    private suspend fun verifyStateAndObserveRequest(
        state: String?,
        observedRequest: ObservedRequest
    ): VerifyEncodedStateResult = customSpanTracer.validateState { span ->
        val result = sessionManager.verifyEncodedInternalState(state)
        when (result) {
            is SuccessVerifyEncodedStateResult -> {
                observeIfStillDrivable(result.session, observedRequest)
                span.setOutcome(Outcome.Success)
            }

            is FailedVerifyEncodedStateResult -> span.setOutcome(Outcome.Refused(result.detailsId))
        }
        result
    }

    /**
     * Handles a business exception that occurred during the business logic of the authorization flow.
     *
     * If the exception is recoverable, it is thrown to be handled by the caller.
     * If the exception is not recoverable and the session is ongoing, the session is marked as failed
     * with the specific error.
     *
     * An exception failing the session is written to the log first, as [LocalizedExceptionHandler.record] writes
     * one answered with a `5xx`: the end-user is shown the error page rather than that status, and the session
     * keeps its code and its values but not its cause. One the session is not failed with is left to whoever
     * surfaces it, so a failure the caller meets again is written once.
     *
     * The [session] is just returned if the exception is null. Or returns the [session] updated
     * by the [InteractiveFlowSessionManager.markAsFailedIfNotRecoverable] method.
     */
    internal suspend fun handleException(
        session: InteractiveFlowSession,
        exception: LocalizedException?
    ): InteractiveFlowSession {
        if (exception == null) {
            return session
        }
        if (exception.recoverable) {
            throw exception
        }
        // A concurrent-modification conflict means another request advanced this shared session. If that
        // request already drove it to a terminal state, route by that current state instead of failing it
        // (which would clobber the winner): a double-submit whose sibling already completed it is answered
        // as any later request on a completed session is. If it is still ongoing we fall through and fail
        // it, honouring the "a conflict fails the session" behaviour.
        if (exception.detailsId == CONCURRENT_MODIFICATION_DETAILS_ID) {
            val current = sessionManager.fetchByIdOrNull(session.id)
            if (current != null && current !is OnGoingInteractiveFlowSession) {
                return current
            }
        }
        return if (session is OnGoingInteractiveFlowSession) {
            exceptionHandler.record(exception, exception)
            sessionManager.markAsFailedIfNotRecoverable(
                session = session,
                error = exception
            )
        } else session
    }
}
