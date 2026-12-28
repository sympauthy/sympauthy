package com.sympauthy.api

import com.sympauthy.api.error.LocalizedExceptionHandler
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.exception.databaseRefusalOrNull
import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.FailedVerifyEncodedStateResult
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowBackManager
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowStepResult
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedBack
import com.sympauthy.business.flow.SuccessVerifyEncodedStateResult
import com.sympauthy.business.flow.VerifyEncodedStateResult
import com.sympauthy.business.flow.interactiveFlowSessionAlreadyCompletedExceptionOf
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.user.User
import com.sympauthy.exception.LocalizedException
import com.sympauthy.platform.database.unstorableTextOrNull
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.Outcome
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
 *
 * **It is also where a route is gated on the step the session stands on.** An entry point taking an
 * [InteractiveFlowRoute] runs its work only where that route is served on the step the session stands on, and
 * otherwise applies nothing and answers where the session stands — `docs/design/interactive-flow.md`.
 */
@Singleton
class InteractiveAuthFlowSessionControllerUtil(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationFlowManager: AuthorizationFlowManager,
    @Inject private val engine: InteractiveFlowEngine,
    @Inject private val backManager: InteractiveFlowBackManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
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
     * Where [session] stands, where [route] answers it within [flow]: the step it stands on, or null where [route]
     * is not served on that step, or where every step has resolved.
     *
     * The step is read once, and without advancing anything, so the route's work decides from the same reading the
     * gate did. That work runs on [InteractiveFlowCurrentStep.session], where the step it was served on is one of the
     * steps even before a request has persisted it.
     */
    private suspend fun servedCurrentStepOrNull(
        session: OnGoingInteractiveFlowSession,
        flow: InteractiveFlow,
        route: InteractiveFlowRoute
    ): InteractiveFlowCurrentStep? {
        return engine.currentStepOrNull(session)
            ?.takeIf { current ->
                route in InteractiveFlowRoute.servedOn(current, current.session, flow) {
                    mfaManager.getUsableMethodTypes(current.session)
                }
            }
    }

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the [state].
     * Then run and return the result of the [run] function.
     *
     * Nothing is gated: what [run] answers is not a step's, and is read whatever step the session stands on.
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
     * What [fetchOnGoingSessionThenRun] does, for a [run] answering a step: it is called only where [route] is
     * served on the step the session stands on, and [mapOffStepToResource] answers instead everywhere else, with the
     * session as it then stands.
     *
     * A [LocalizedException] thrown by reading the step is handled as [handleException] handles one: if
     * recoverable, it is thrown; if unrecoverable, the session is marked as failed and [mapOffStepToResource] answers
     * with it.
     */
    suspend fun <Resource> fetchOnGoingSessionThenRun(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> Resource,
        mapOffStepToResource: suspend (InteractiveFlowSession, InteractiveFlow) -> Resource
    ): Resource = runOnServedStep(
        state = state,
        observedRequest = observedRequest,
        route = route,
        run = { session, flow, _ -> run(session, flow) },
        mapOffStepToResource = mapOffStepToResource
    )

    /**
     * What the gated [fetchOnGoingSessionThenRun] does, handing [run] the step the session stands on as well.
     */
    private suspend fun <Resource> runOnServedStep(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) -> Resource,
        mapOffStepToResource: suspend (InteractiveFlowSession, InteractiveFlow) -> Resource
    ): Resource = fetchOnGoingSessionThenRun(state, observedRequest) { session, flow ->
        val current = try {
            servedCurrentStepOrNull(session, flow, route)
        } catch (e: LocalizedException) {
            return@fetchOnGoingSessionThenRun mapOffStepToResource(handleException(session, e), flow)
        }
        if (current != null) {
            run(current.session, flow, current)
        } else {
            mapOffStepToResource(session, flow)
        }
    }

    /**
     * What [fetchOnGoingSessionThenRun] does for a [route], handing [run] the session's [User] as well.
     */
    suspend fun <Resource> fetchOnGoingSessionWithUserThenRun(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> Resource,
        mapOffStepToResource: suspend (InteractiveFlowSession, InteractiveFlow) -> Resource
    ): Resource = fetchOnGoingSessionThenRun(
        state = state,
        observedRequest = observedRequest,
        route = route,
        run = { session, flow -> run(session, flow, sessionManager.getUser(session)) },
        mapOffStepToResource = mapOffStepToResource
    )

    /**
     * What [fetchOnGoingSessionWithUserThenRun] does, for a step's `GET` that answers a session that has ended
     * with `ctrl.flow.not_ongoing`, handing [run] the step the session stands on as well: where [route] is not served
     * on that step, the session is moved on and [mapRedirectUriToResource] answers where the end-user must be
     * redirected instead.
     */
    suspend fun <Resource> fetchOnGoingSessionWithUserThenRunOrRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep) -> Resource,
        mapRedirectUriToResource: suspend (URI) -> Resource
    ): Resource = runOnServedStep(
        state = state,
        observedRequest = observedRequest,
        route = route,
        run = { session, flow, current -> run(session, flow, sessionManager.getUser(session), current) },
        mapOffStepToResource = { session, flow -> mapRedirectUriToResource(redirectToCurrentStep(session, flow)) }
    )

    /**
     * What [fetchOnGoingSessionWithUserThenRunOrRedirect] does, for a step's `GET` that may settle its step rather than
     * draw its page: where [run] answers null, it moved the session on, and [mapRedirectUriToResource] answers where
     * the session now stands, read afresh since [run] wrote it. A [LocalizedException] [run] throws is handled as
     * [handleException] handles one: if recoverable, it is thrown; if unrecoverable, the session is marked as failed
     * and [mapRedirectUriToResource] answers its error page.
     */
    suspend fun <Resource> fetchOnGoingSessionWithUserThenRunOrMoveOn(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep) -> Resource?,
        mapRedirectUriToResource: suspend (URI) -> Resource
    ): Resource = runOnServedStep(
        state = state,
        observedRequest = observedRequest,
        route = route,
        run = { session, flow, current ->
            val user = sessionManager.getUser(session)
            val movedOnSession = try {
                run(session, flow, user, current)?.let { return@runOnServedStep it }
                sessionManager.fetchByIdOrNull(session.id) ?: session
            } catch (e: LocalizedException) {
                handleException(session, e)
            }
            mapRedirectUriToResource(redirectToCurrentStep(movedOnSession, flow))
        },
        mapOffStepToResource = { session, flow -> mapRedirectUriToResource(redirectToCurrentStep(session, flow)) }
    )

    /**
     * Call the [run] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the
     * [state], and the step it stands on, where [route] is served on that step. Then run and return the result of:
     * - [mapRedirectUriToResource] if the end-user is expected to be redirected to a different step.
     * - [mapResultToResource] if the end-user is expected to perform an action to complete the step.
     *
     * If the operation is only meant to redirect the end-user to a different step, the [mapResultToResource] parameter
     * may be set to null.
     *
     * It expects the [run] to either return a value if the end-user is expected to perform an action to complete the
     * step or return null if the end-user is expected to be redirected to a different step. Where [route] is not
     * served on the step the session stands on, [run] is not called, and the end-user is redirected to that step.
     *
     * [LocalizedException] thrown by the [run] function, or by reading the step, will be caught and handled
     * differently:
     * - if recoverable, the [LocalizedException] will be simply thrown to be handled by the exception handler.
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) -> Result?,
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
                servedCurrentStepOrNull(onGoingSession, flow, route)
                    ?.let { run(it.session, flow, it) } to null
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
     * What [fetchOnGoingSessionThenRunAndRedirect] does, handing [run] the session's [User] beside the step it stands
     * on.
     */
    suspend fun <Result, FlowResource> fetchOnGoingSessionWithUserThenRunAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        run: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep) -> Result?,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
        mapResultToResource: (suspend (Result) -> FlowResource)? = null,
    ): FlowResource = fetchOnGoingSessionThenRunAndRedirect(
        state = state,
        observedRequest = observedRequest,
        route = route,
        run = { session, flow, current -> run(session, flow, sessionManager.getUser(session), current) },
        mapRedirectUriToResource = mapRedirectUriToResource,
        mapResultToResource = mapResultToResource
    )

    /**
     * Call the [update] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the
     * [state], and the step it stands on or null where every step has resolved. Return the result of
     * [mapRedirectUriToResource] containing the URI where the end-user must be redirected to continue the
     * authorization flow.
     *
     * Nothing is gated: [update] is called whatever step the session stands on, and decides from that step itself
     * what it applies.
     *
     * [LocalizedException] thrown by the [update] function, or by reading the step, will be caught and handled
     * differently:
     * - if recoverable, the [LocalizedException] will be simply thrown to be handled by the exception handler.
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     */
    suspend fun <FlowResource> fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) ->
        InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource = updateAndRedirect(
        state = state,
        observedRequest = observedRequest,
        update = { session, flow ->
            val current = engine.currentStepOrNull(session)
            update(current?.session ?: session, flow, current)
        },
        mapRedirectUriToResource = mapRedirectUriToResource
    )

    /**
     * Call the [update] function with the [OnGoingInteractiveFlowSession] and [InteractiveFlow] associated to the
     * [state], and the step it stands on, where [route] is served on that step. Return the result of
     * [mapRedirectUriToResource] containing the URI where the end-user must be redirected to continue the
     * authorization flow.
     *
     * [update] applies what the end-user submitted to complete the current step of the authorization flow
     * (ex. the login and password they signed in with), and answers the session that resulted. Where [route] is not
     * served on the step the session stands on, it is not called: nothing is applied, and the end-user is redirected
     * to that step.
     *
     * [LocalizedException] thrown by the [update] function, or by reading the step, will be caught and handled
     * differently:
     * - if recoverable, the [LocalizedException] will be simply thrown to be handled by the exception handler.
     * - if unrecoverable, the [InteractiveFlowSession] will be marked as failed and the end-user will be redirected to
     *   the error page.
     */
    suspend fun <FlowResource> fetchOnGoingSessionThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
        InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource = updateAndRedirect(
        state = state,
        observedRequest = observedRequest,
        update = { session, flow ->
            servedCurrentStepOrNull(session, flow, route)?.let { update(it.session, flow, it) } ?: session
        },
        mapRedirectUriToResource = mapRedirectUriToResource
    )

    /**
     * What [fetchOnGoingSessionThenUpdateAndRedirect] does, handing [update] the session's [User] rather than the
     * step it stands on.
     */
    suspend fun <FlowResource> fetchOnGoingSessionWithUserThenUpdateAndRedirect(
        state: String?,
        observedRequest: ObservedRequest,
        route: InteractiveFlowRoute,
        update: suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> InteractiveFlowSession,
        mapRedirectUriToResource: suspend (URI) -> FlowResource,
    ): FlowResource = fetchOnGoingSessionThenUpdateAndRedirect(
        state = state,
        observedRequest = observedRequest,
        route = route,
        update = { session, flow, _ -> update(session, flow, sessionManager.getUser(session)) },
        mapRedirectUriToResource = mapRedirectUriToResource
    )

    /**
     * Resolve the session associated to the [state], apply [update] to it where it is still running, and return the
     * result of [mapRedirectUriToResource] containing the URI where the end-user must be redirected next.
     */
    private suspend fun <FlowResource> updateAndRedirect(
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
     * If the exception is recoverable, it is thrown to be handled by the caller, and so is one caused by a call the
     * database's circuit breaker refused: the request is answered `temporarily_unavailable`, and the session stays
     * where the work before that call left it, for the step to be sent again. So is one caused by a statement holding a
     * text the database cannot store: the request is answered `value.invalid_character`, for the end-user to send
     * something else.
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
        if (exception.recoverable ||
            exception.databaseRefusalOrNull() != null ||
            exception.unstorableTextOrNull() != null
        ) {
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
