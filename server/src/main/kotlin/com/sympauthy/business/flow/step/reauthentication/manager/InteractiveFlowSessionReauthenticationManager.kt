package com.sympauthy.business.flow.step.reauthentication.manager

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.step.reauthentication.mapper.InteractiveFlowSessionReauthenticationMapper
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.step.reauthentication.model.InteractiveFlowSessionReauthentication
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.securitycontext.model.ObservedRequest
import com.sympauthy.business.user.model.User
import com.sympauthy.data.model.InteractiveFlowSessionReauthenticationEntity
import com.sympauthy.data.repository.InteractiveFlowSessionReauthenticationRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager in charge of the re-authentication progress attached to an [InteractiveFlowSession] by an
 * [com.sympauthy.business.flow.model.InteractiveFlowStep.REAUTHENTICATION] gate. It provides methods to:
 * - name the account the gate asks the end-user to prove, when the gate is put on a session.
 * - fetch the re-authentication record of a session.
 * - mark that account's primary credential as proven (the resolved marker of the REAUTHENTICATION step).
 *
 * It depends on nothing that reaches the flow engine, so the step handler can inject it without a cycle.
 */
@Singleton
open class InteractiveFlowSessionReauthenticationManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val oauth2Manager: InteractiveFlowSessionOAuth2Manager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val reauthenticationRepository: InteractiveFlowSessionReauthenticationRepository,
    @Inject private val reauthenticationMapper: InteractiveFlowSessionReauthenticationMapper,
) {

    /**
     * Return the [InteractiveFlowSessionReauthentication] record attached to the [session], or null if the
     * session carries no re-authentication gate.
     */
    suspend fun fetchReauthenticationOrNull(session: InteractiveFlowSession): InteractiveFlowSessionReauthentication? {
        return reauthenticationRepository.findBySessionId(session.id)
            ?.let(reauthenticationMapper::toInteractiveFlowSessionReauthentication)
    }

    /**
     * Name [user] as the account the re-authentication gate of [session] asks the end-user to prove, with no
     * credential proven yet.
     */
    suspend fun saveReauthentication(
        session: OnGoingInteractiveFlowSession,
        user: User
    ): InteractiveFlowSessionReauthentication {
        val entity = InteractiveFlowSessionReauthenticationEntity(
            sessionId = session.id,
            userId = user.id,
            primaryCredentialProvenDate = null
        )
        reauthenticationRepository.save(entity)
        return reauthenticationMapper.toInteractiveFlowSessionReauthentication(entity)
    }

    /**
     * Record that the end-user of [session] has just proven a primary credential of the account [reauthentication]
     * names — the password identified by [passwordId], or a provider already linked to it where [passwordId] is
     * null — from the place [observedRequest] names, and return the session as it now stands.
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
        reauthentication: InteractiveFlowSessionReauthentication,
        passwordId: UUID?,
        observedRequest: ObservedRequest
    ): OnGoingInteractiveFlowSession {
        userSecurityContextManager.markProven(session.id, observedRequest)
        return markPrimaryCredentialProven(session, reauthentication, passwordId)
    }

    /**
     * Sign the account [reauthentication] names into [session] where it has no user yet, and record its primary
     * credential proven.
     *
     * The two are written all or none: a session signed in with the proof unrecorded would hold the gate on its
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
        reauthentication: InteractiveFlowSessionReauthentication,
        passwordId: UUID?
    ): OnGoingInteractiveFlowSession {
        if (session.userId != null && session.userId != reauthentication.userId) {
            throw internalBusinessExceptionOf("flow.reauthentication.session_user_mismatch")
        }
        val authenticated = if (session.userId == null) {
            sessionManager.setAuthenticatedUserId(session, reauthentication.userId)
                .also { oauth2Manager.setAuthenticationDate(it, passwordId) }
        } else {
            session
        }
        reauthenticationRepository.update(
            InteractiveFlowSessionReauthenticationEntity(
                sessionId = reauthentication.sessionId,
                userId = reauthentication.userId,
                primaryCredentialProvenDate = LocalDateTime.now()
            )
        )
        return authenticated
    }
}
