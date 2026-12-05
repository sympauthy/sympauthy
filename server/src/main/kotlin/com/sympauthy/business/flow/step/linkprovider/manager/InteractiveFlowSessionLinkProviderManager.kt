package com.sympauthy.business.flow.step.linkprovider.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.step.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.step.linkprovider.mapper.InteractiveFlowSessionLinkProviderMapper
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.step.linkprovider.model.InteractiveFlowSessionLinkProvider
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.reauthentication.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.data.model.InteractiveFlowSessionLinkProviderEntity
import com.sympauthy.data.repository.InteractiveFlowSessionLinkProviderRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI

/**
 * Manager owning the [InteractiveFlowStep.LINK_PROVIDER] step end to end. It provides methods to:
 * - fetch / store the link intent (the target provider) attached to a session.
 * - start an [InteractiveFlowType.LINK_PROVIDER] session for an already-identified user (client- or
 *   admin-initiated provider linking).
 * - put a provider link in front of every step of a session whose provider sign-in collided with an existing
 *   account.
 *
 * The fetch / store methods are deliberately thin (repository + mapper only) so the step handler can inject
 * this manager without introducing a dependency cycle through the flow engine.
 */
@Singleton
open class InteractiveFlowSessionLinkProviderManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val confirmManager: InteractiveFlowSessionConfirmManager,
    @Inject private val reauthenticationManager: InteractiveFlowSessionReauthenticationManager,
    @Inject private val linkProviderRepository: InteractiveFlowSessionLinkProviderRepository,
    @Inject private val linkProviderMapper: InteractiveFlowSessionLinkProviderMapper,
    @Inject private val userManager: UserManager,
) {

    /**
     * Return the [InteractiveFlowSessionLinkProvider] intent attached to the [session], or null if the session
     * carries no link-provider step.
     */
    suspend fun fetchLinkProviderOrNull(session: InteractiveFlowSession): InteractiveFlowSessionLinkProvider? {
        return linkProviderRepository.findBySessionId(session.id)
            ?.let(linkProviderMapper::toInteractiveFlowSessionLinkProvider)
    }

    /**
     * Store (upsert) the target [providerId] to link on the [session]'s link-provider record, restricted to the
     * identity [subject] at it where [subject] is not null.
     */
    suspend fun setLinkProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String,
        subject: String?
    ): InteractiveFlowSessionLinkProvider {
        val entity = InteractiveFlowSessionLinkProviderEntity(
            sessionId = session.id,
            providerId = providerId,
            subject = subject
        )
        if (linkProviderRepository.findBySessionId(session.id) != null) {
            linkProviderRepository.update(entity)
        } else {
            linkProviderRepository.save(entity)
        }
        return linkProviderMapper.toInteractiveFlowSessionLinkProvider(entity)
    }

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
        setLinkProvider(sessionWithUser, providerId, subject = null)
        return sessionWithUser
    }

    /**
     * Put, in front of every step [session] carries, the gates that link the identity [subject] at
     * [providerId] to the committed account [user] — an [InteractiveFlowStep.REAUTHENTICATION] proving [user],
     * then the [InteractiveFlowStep.LINK_PROVIDER] itself — and return the session as it now stands.
     *
     * In front of every step, rather than of the sign-in or the sign-up, so that the re-authentication drives
     * the session even where another gate already stands there, such as a password reset the end-user started and
     * left.
     *
     * The session's user is left unset: proving [user] is what sets it. A gate skipped or reordered therefore
     * strands the end-user on the session's sign-in rather than letting it run on an account nobody proved. The link is bound to [subject], since the end-user approved attaching the identity they signed in
     * with and no other.
     *
     * [user] must be an account this server has finished creating, which is checked before anything is written,
     * since the link is written as a committed one.
     *
     * Both gates and both records are written together, so a failure leaves the session as it was rather than
     * gated on a re-authentication naming no account, or linking a provider no gate proved the account for.
     */
    @Transactional
    open suspend fun insertLinkProviderGates(
        session: OnGoingInteractiveFlowSession,
        user: User,
        providerId: String,
        subject: String
    ): OnGoingInteractiveFlowSession {
        userManager.checkPromoted(user.id)
        val gated = sessionManager.prependSteps(
            session = session,
            steps = listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
        )
        reauthenticationManager.saveReauthentication(gated, user)
        setLinkProvider(gated, providerId, subject)
        return gated
    }
}
