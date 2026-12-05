package com.sympauthy.business.flow.type.linkprovider.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.linkprovider.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.step.reauthentication.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Manager starting the sessions of the [InteractiveFlowType.LINK_PROVIDER] type: a link of a provider a client or an
 * administrator asks for on a user's behalf.
 */
@Singleton
open class LinkProviderInteractiveFlowTypeManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val confirmManager: InteractiveFlowSessionConfirmManager,
    @Inject private val reauthenticationManager: InteractiveFlowSessionReauthenticationManager,
    @Inject private val linkProviderManager: InteractiveFlowSessionLinkProviderManager,
    @Inject private val userManager: UserManager,
) {

    /**
     * Start a [InteractiveFlowType.LINK_PROVIDER] session for the already-identified [userId] to link the
     * provider [providerId] to their account, returning the end-user to [returnUri] however it ends (as a
     * [InteractiveFlowRedirectType.PLAIN] redirect, with the [returnState] the request carried), in a single
     * transaction.
     *
     * The action is initiated on the end-user's behalf — by a client, or by an administrator when
     * [initiatingClientId] is null — so the session is gated by a prepended [InteractiveFlowStep.CONFIRM]
     * step whose parameter (including [initiatingClientId]) is stored on the confirm record. The session runs
     * the ordered steps `[CONFIRM, REAUTHENTICATION, LINK_PROVIDER]`.
     *
     * The [InteractiveFlowStep.REAUTHENTICATION] gate is a deliberate, security-load-bearing choice —
     * **do not remove it**:
     *
     * Linking a provider mints a **durable login credential** on the account (unlike MFA enrollment, which only
     * adds a factor). The caller merely *names* the end-user — a client through their access token, or an
     * administrator through the user id — which authorizes the caller to act for that user but proves nothing
     * about who is driving the browser that completes the link. A client-presented token cannot stand in for
     * that proof: it is presented server-side, its `iat` is token-issuance (not an `auth_time`) and is
     * refresh-forgeable, and there is no end-user browser session to measure freshness against. Without an
     * interactive re-authentication bound to the fixed [OnGoingInteractiveFlowSession.userId], anyone able to
     * drive the browser (a stolen token, a shared device, a compromised client) could attach a provider they
     * control and take over the account. Re-authentication is the only proof that the browser user genuinely
     * owns the account; it *confirms* the pre-set user and must never *establish* a different one.
     *
     * [user] must be an account this server has finished creating, which is checked before anything is
     * written: a caller naming one an interactive flow session is still signing up would be attaching a login
     * credential to an account that does not exist yet, and could be made to exist afterwards by whoever owns
     * that session.
     *
     * The [returnUri] must have been validated against the named client's return URIs by the caller before
     * reaching here.
     *
     * The session, its binding to [user], its confirm record, the account its re-authentication proves and the
     * provider it links are written together, so a failure saving any record leaves no session behind for
     * [user] — one no state was ever handed out for, which the admin surface would list until it expired.
     */
    @Transactional
    open suspend fun startLinkProviderSession(
        user: User,
        providerId: String,
        returnUri: URI,
        returnState: String?,
        flow: AuthorizationFlow,
        initiatingClientId: String?,
    ): OnGoingInteractiveFlowSession {
        // By id though [user] is in hand: promotion is the record's state, not its identity, so it is read
        // again inside this transaction rather than taken from a copy the caller may have read earlier.
        userManager.checkPromoted(user.id)
        val session = sessionManager.newSession(
            flowType = InteractiveFlowType.LINK_PROVIDER,
            steps = listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
            ),
            initiatingClientId = initiatingClientId,
            flow = flow,
            handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN, returnState),
        ) as? OnGoingInteractiveFlowSession
            ?: throw internalBusinessExceptionOf("flow.link_provider.start.not_ongoing")
        val sessionWithUser = sessionManager.setAuthenticatedUserId(session, user.id)
        confirmManager.setConfirm(
            session = sessionWithUser,
            action = ConfirmActionType.LINK_PROVIDER,
            clientId = initiatingClientId
        )
        reauthenticationManager.saveReauthentication(sessionWithUser, user)
        linkProviderManager.setLinkProvider(sessionWithUser, providerId, subject = null)
        return sessionWithUser
    }
}
