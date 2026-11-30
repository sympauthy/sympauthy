package com.sympauthy.business.flow.link.manager

import com.sympauthy.business.flow.manager.InteractiveFlowPurposeHandler
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PurposeDebugInformation
import com.sympauthy.business.flow.provider.manager.InteractiveFlowSessionOAuth2ProviderManager
import com.sympauthy.business.flow.provider.manager.InteractiveFlowSessionProviderManager
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowPurposeHandler] for [InteractiveFlowPurpose.LINK_PROVIDER].
 *
 * Drives the end-user to authorize with the target provider (its id is on the session's link-provider record)
 * so it can be linked to the session's [OnGoingInteractiveFlowSession.userId]. The purpose is resolved once the
 * durable link exists — i.e. the target provider is linked to the session user — and asks for nothing while the
 * session has no user: the re-authentication gate in front of it is what sets one, and a link to nobody is not
 * a step.
 *
 * The link itself is created in the provider callback
 * ([InteractiveFlowSessionOAuth2ProviderManager.signInOrSignUpUsingProvider]),
 * next to claim resolution and behind the conflict checks — mirroring how the re-authentication gate confirms
 * in the callback (the resolved provider claims exist only there). This handler stays pure: it only reads the
 * durable link state, and has no terminal effect.
 */
@Singleton
class LinkProviderInteractiveFlowPurposeHandler(
    @Inject private val linkProviderManager: InteractiveFlowSessionLinkProviderManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerManager: InteractiveFlowSessionProviderManager,
) : InteractiveFlowPurposeHandler {

    override val purpose = InteractiveFlowPurpose.LINK_PROVIDER

    override suspend fun nextStepOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowStep? {
        val providerId = linkProviderManager.fetchLinkProviderOrNull(session)?.providerId ?: return null
        val userId = session.userId ?: return null
        val alreadyLinked = providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, providerId) != null
        return if (alreadyLinked) null else InteractiveFlowStep.AuthorizeProvider(providerId)
    }

    /**
     * Which provider is to be linked, which identity at it where the link is bound to one, and which provider the
     * end-user is away authorizing with right now.
     *
     * The second is read from [com.sympauthy.business.flow.model.InteractiveFlowSessionProvider], which the
     * OAuth2 sign-in leg also names — so two purposes of one session may each report the provider in flight.
     * That is preferable to a session-level bucket, which would put the value where no purpose owns it.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<PurposeDebugInformation> {
        val linkProvider = linkProviderManager.fetchLinkProviderOrNull(session)
        return listOf(
            PurposeDebugInformation.Text("target_provider_id", linkProvider?.providerId),
            PurposeDebugInformation.Text("target_subject", linkProvider?.subject),
            PurposeDebugInformation.Text(
                "authorizing_provider_id",
                providerManager.fetchProviderOrNull(session)?.providerId
            )
        )
    }
}
