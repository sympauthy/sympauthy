package com.sympauthy.business.flow.step.linkprovider.manager

import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.linkprovider.mapper.InteractiveFlowSessionStepLinkProviderMapper
import com.sympauthy.business.flow.step.linkprovider.model.InteractiveFlowSessionStepLinkProvider
import com.sympauthy.business.flow.step.reauthentication.manager.ReauthenticationInteractiveFlowStepManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.data.model.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderEntity
import com.sympauthy.data.repository.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager owning the [InteractiveFlowStep.LINK_PROVIDER] step end to end. It provides methods to:
 * - fetch / store the link intent (the target provider) attached to a session.
 * - put a provider link in front of every step of a session whose provider sign-in collided with an existing
 *   account.
 *
 * Starting an [InteractiveFlowType.LINK_PROVIDER] session is its type's,
 * [com.sympauthy.business.flow.type.linkprovider.manager.LinkProviderInteractiveFlowTypeManager].
 */
@Singleton
open class LinkProviderInteractiveFlowStepManager(
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val reauthenticationManager: ReauthenticationInteractiveFlowStepManager,
    @Inject private val linkProviderRepository: InteractiveFlowSessionStepLinkProviderRepository,
    @Inject private val linkProviderMapper: InteractiveFlowSessionStepLinkProviderMapper,
    @Inject private val userManager: UserManager,
) {

    /**
     * Return the [InteractiveFlowSessionStepLinkProvider] intent attached to the [session], or null if the session
     * carries no link-provider step.
     */
    suspend fun fetchLinkProviderOrNull(session: InteractiveFlowSession): InteractiveFlowSessionStepLinkProvider? {
        return linkProviderRepository.findBySessionId(session.id)
            ?.let(linkProviderMapper::toInteractiveFlowSessionStepLinkProvider)
    }

    /**
     * Store (upsert) the target [providerId] to link on the [session]'s link-provider record, restricted to the
     * identity [subject] at it where [subject] is not null.
     */
    suspend fun setLinkProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String,
        subject: String?
    ): InteractiveFlowSessionStepLinkProvider {
        val entity = InteractiveFlowSessionStepLinkProviderEntity(
            sessionId = session.id,
            providerId = providerId,
            subject = subject
        )
        if (linkProviderRepository.findBySessionId(session.id) != null) {
            linkProviderRepository.update(entity)
        } else {
            linkProviderRepository.save(entity)
        }
        return linkProviderMapper.toInteractiveFlowSessionStepLinkProvider(entity)
    }

    /**
     * Take out of [session] the gates [insertLinkProviderGates] put in front of it, with their records, and return
     * the session as it now stands: the end-user went back from proving the existing account their provider sign-in
     * met, rather than linking the provider to it.
     *
     * Both gates and both records go together, for the reason they were written together.
     */
    @Transactional
    open suspend fun withdrawLinkProviderGates(
        session: OnGoingInteractiveFlowSession
    ): OnGoingInteractiveFlowSession {
        val withdrawn = sessionManager.removeSteps(session, LINK_PROVIDER_GATES)
        reauthenticationManager.deleteReauthentication(withdrawn)
        linkProviderRepository.deleteBySessionIdIn(listOf(withdrawn.id))
        return withdrawn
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
     * strands the end-user on the session's sign-in rather than letting it run on an account nobody proved. The
     * link is bound to [subject], since the end-user approved attaching the identity they signed in with and no
     * other.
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
        val gated = sessionManager.prependSteps(session = session, steps = LINK_PROVIDER_GATES)
        reauthenticationManager.saveReauthentication(gated, user)
        setLinkProvider(gated, providerId, subject)
        return gated
    }

    private companion object {
        /**
         * The gates a provider sign-in meeting an existing account puts in front of a session, in the order they
         * run.
         */
        val LINK_PROVIDER_GATES = listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
    }
}
