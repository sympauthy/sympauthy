package com.sympauthy.business.flow.type.mfaenrollment.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Manager starting the sessions of the [InteractiveFlowType.MFA_ENROLLMENT] type: an enrollment a client or an
 * administrator asks for on a user's behalf.
 */
@Singleton
open class MfaEnrollmentInteractiveFlowTypeManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val confirmManager: InteractiveFlowSessionConfirmManager,
    @Inject private val userManager: UserManager,
) {

    /**
     * Start a standalone MFA enrollment [InteractiveFlowSession] for the [user] within the [flow], storing on
     * the session the [returnUri] the end-user is redirected back to however the enrollment ends (as a
     * [InteractiveFlowRedirectType.PLAIN] redirect), with the [returnState] the request carried, in a single
     * transaction.
     *
     * The enrollment is initiated on the end-user's behalf — by a client, or by an administrator when
     * [initiatingClientId] is null — so the session is gated by an [InteractiveFlowStep.CONFIRM] step
     * prepended in front of [InteractiveFlowStep.MFA_ENROLLMENT]: the end-user must explicitly approve the
     * enrollment before it begins. The confirm parameter — including [initiatingClientId] (null for an
     * administrator) — is stored on the session's confirm record in the same transaction.
     *
     * The [returnUri] must have been validated against the named client's return URIs by the caller before
     * reaching here.
     *
     * The session, its binding to [user] and its confirm record are written together, so a failure saving
     * the confirm record leaves no session behind for [user] — one no state was ever handed out for, which
     * the admin surface would list until it expired.
     */
    @Transactional
    open suspend fun startMfaEnrollmentSession(
        user: User,
        returnUri: URI,
        returnState: String?,
        flow: AuthorizationFlow,
        initiatingClientId: String?,
    ): OnGoingInteractiveFlowSession {
        // The user arrives from a client's access token or an administrator's path parameter, neither of
        // which is the session that would be entitled to an account still being signed up. By id though
        // [user] is in hand: promotion is the record's state, not its identity, so it is read again inside
        // this transaction rather than taken from a copy the caller may have read earlier.
        userManager.checkPromoted(user.id)
        val session = sessionManager.newSession(
            flowType = InteractiveFlowType.MFA_ENROLLMENT,
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
            initiatingClientId = initiatingClientId,
            flow = flow,
            handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN, returnState),
        ) as? OnGoingInteractiveFlowSession
            ?: throw internalBusinessExceptionOf("flow.mfa.enrollment.start.not_ongoing")
        val sessionWithUser = sessionManager.setAuthenticatedUserId(session, user.id)
        confirmManager.setConfirm(
            session = sessionWithUser,
            action = ConfirmActionType.ENROLL_MFA,
            clientId = initiatingClientId
        )
        return sessionWithUser
    }
}
