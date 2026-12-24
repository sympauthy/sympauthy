package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.establishingStepOrNull
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.securitycontext.ObservedRequest
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.user.User
import com.sympauthy.data.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationEntity
import com.sympauthy.data.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager in charge of the re-authentication progress attached to an [InteractiveFlowSession] by an
 * [com.sympauthy.business.flow.InteractiveFlowStep.REAUTHENTICATION] gate. It provides methods to:
 * - name the account the gate asks the end-user to prove, when the gate is put on a session.
 * - fetch the re-authentication record of a session.
 * - mark that account's primary credential as proven (the resolved marker of the REAUTHENTICATION step).
 *
 * It depends on nothing that reaches the flow engine, so the step handler can inject it without a cycle.
 */
@Singleton
open class ReauthenticationInteractiveFlowStepManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val reauthenticationRepository: InteractiveFlowSessionStepReauthenticationRepository,
    @Inject private val reauthenticationMapper: InteractiveFlowSessionStepReauthenticationMapper,
) {

    /**
     * Return the [InteractiveFlowSessionStepReauthentication] record attached to the [session], or null if the
     * session carries no re-authentication gate.
     */
    suspend fun fetchReauthenticationOrNull(
        session: InteractiveFlowSession
    ): InteractiveFlowSessionStepReauthentication? {
        return reauthenticationRepository.findBySessionId(session.id)
            ?.let(reauthenticationMapper::toInteractiveFlowSessionStepReauthentication)
    }

    /**
     * Name [user] as the account the re-authentication gate of [session] asks the end-user to prove, with no
     * credential proven yet.
     */
    suspend fun saveReauthentication(
        session: OnGoingInteractiveFlowSession,
        user: User
    ): InteractiveFlowSessionStepReauthentication {
        val entity = InteractiveFlowSessionStepReauthenticationEntity(
            sessionId = session.id,
            userId = user.id,
            primaryCredentialProvenDate = null
        )
        reauthenticationRepository.save(entity)
        return reauthenticationMapper.toInteractiveFlowSessionStepReauthentication(entity)
    }

    /**
     * Take back the proof the end-user gave of the account the re-authentication of [session] names, which stays
     * named, and return the session as it now stands: where the proof is what gave the session its account — the
     * gate stands in front of a sign-in — the session holds none again until it is proven.
     *
     * The second factor the proof was followed by is the caller's to take out first, as
     * [com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager.withdrawSecondFactor] does.
     */
    suspend fun markPrimaryCredentialUnproven(
        session: OnGoingInteractiveFlowSession
    ): OnGoingInteractiveFlowSession {
        val reauthentication = fetchReauthenticationOrNull(session) ?: return session
        reauthenticationRepository.update(
            InteractiveFlowSessionStepReauthenticationEntity(
                sessionId = reauthentication.sessionId,
                userId = reauthentication.userId,
                primaryCredentialProvenDate = null
            )
        )
        return if (session.establishingStepOrNull != null && session.userId != null) {
            sessionManager.unsetAuthenticatedUserId(session)
        } else {
            session
        }
    }

    /**
     * Delete the re-authentication record of [session], where the gate it belongs to is taken out of it.
     */
    suspend fun deleteReauthentication(session: OnGoingInteractiveFlowSession) {
        reauthenticationRepository.deleteBySessionIdIn(listOf(session.id))
    }

    /**
     * Record that the end-user of [session] has just proven a primary credential of the account [reauthentication]
     * names — the password identified by [passwordId], the passkey identified by [passkeyId], or a provider already
     * linked to it where both are null — from the place [observedRequest] names, and return the session as it now
     * stands. [authenticationDate] is when a provider states the person authenticated there, null for a credential
     * proven now.
     *
     * The caller must have checked that the credential resolves to that account: this records the proof, and
     * refuses nothing.
     *
     * A session with no user yet — a gate put in front of a sign-in — is signed in as that account, as a sign-in
     * would sign it in. The gate never establishes any other account, and until this the session has none, so a
     * step after the gate cannot run on an account nobody proved.
     *
     * The place is stamped first and on its own, since the stamp fails quietly and a failed statement aborts a
     * transaction on PostgreSQL.
     */
    suspend fun markAccountProven(
        session: OnGoingInteractiveFlowSession,
        reauthentication: InteractiveFlowSessionStepReauthentication,
        passwordId: UUID?,
        observedRequest: ObservedRequest,
        passkeyId: UUID? = null,
        authenticationDate: LocalDateTime? = null
    ): OnGoingInteractiveFlowSession {
        userSecurityContextManager.markProven(session.id, observedRequest)
        return markPrimaryCredentialProven(session, reauthentication, passwordId, passkeyId, authenticationDate)
    }

    /**
     * Sign the account [reauthentication] names into [session] where it has no user yet, and record its primary
     * credential proven, by the passkey identified by [passkeyId] where one proved it — which passes the session's
     * second factor too. The account signed in is stamped as authenticated at [authenticationDate], or now where it is
     * null.
     *
     * The writes are all or none: a session signed in with the proof unrecorded would hold the gate on its
     * sign-in step while the steps after it read the session as signed in.
     *
     * Throws the internal `flow.reauthentication.session_user_mismatch` where [session] already holds an account
     * other than the one [reauthentication] names: nothing gives a session another account while a
     * re-authentication names one, so such a session was signed in by a path that broke that rule, and proving
     * the named account must not carry it on.
     */
    @Transactional
    internal open suspend fun markPrimaryCredentialProven(
        session: OnGoingInteractiveFlowSession,
        reauthentication: InteractiveFlowSessionStepReauthentication,
        passwordId: UUID?,
        passkeyId: UUID? = null,
        authenticationDate: LocalDateTime? = null
    ): OnGoingInteractiveFlowSession {
        if (session.userId != null && session.userId != reauthentication.userId) {
            throw internalBusinessExceptionOf("flow.reauthentication.session_user_mismatch")
        }
        val authenticated = if (session.userId == null) {
            sessionManager.setAuthenticatedUserId(session, reauthentication.userId)
                .also { authorizationManager.setAuthenticationDate(it, passwordId, passkeyId, authenticationDate) }
        } else {
            session
        }
        reauthenticationRepository.update(
            InteractiveFlowSessionStepReauthenticationEntity(
                sessionId = reauthentication.sessionId,
                userId = reauthentication.userId,
                primaryCredentialProvenDate = LocalDateTime.now(),
                passkeyId = passkeyId
            )
        )
        return if (passkeyId != null) sessionManager.setMfaPassed(authenticated) else authenticated
    }
}
