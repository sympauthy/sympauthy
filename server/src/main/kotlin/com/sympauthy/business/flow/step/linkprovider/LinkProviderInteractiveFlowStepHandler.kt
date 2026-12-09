package com.sympauthy.business.flow.step.linkprovider

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.provider.InteractiveFlowSessionProviderManager
import com.sympauthy.business.provider.ProviderClaimsManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for [InteractiveFlowStep.LINK_PROVIDER].
 *
 * Drives the end-user to authorize with the target provider (its id is on the session's link-provider record)
 * so it can be linked to the session's [OnGoingInteractiveFlowSession.userId]. The step is resolved once the
 * durable link exists — i.e. the target provider is linked to the session user — and asks for nothing while the
 * session has no user: the re-authentication gate in front of it is what sets one, and a link to nobody is not
 * a step.
 *
 * The link itself is created by [LinkProviderCredentialApplier] once the provider callback has verified the
 * identity, behind the conflict checks — as the re-authentication gate's proof is (the resolved provider claims
 * exist only there). This handler stays pure: it only reads the durable link state, and has no terminal effect.
 */
@Singleton
class LinkProviderInteractiveFlowStepHandler(
    @Inject private val linkProviderManager: LinkProviderInteractiveFlowStepManager,
    @Inject private val providerClaimsManager: ProviderClaimsManager,
    @Inject private val providerManager: InteractiveFlowSessionProviderManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.LINK_PROVIDER

    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val providerId = linkProviderManager.fetchLinkProviderOrNull(session)?.providerId ?: return null
        val userId = session.userId ?: return null
        val alreadyLinked = providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, providerId) != null
        return if (alreadyLinked) null else InteractiveFlowStepPage.AuthorizeProvider(providerId)
    }

    /**
     * [PreparedUndo.Stop]: the provider is linked to the account once this step is settled, and undoing a link is an
     * operation on the account rather than a page's way back.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo = PreparedUndo.Stop

    /**
     * Which provider is to be linked, which identity at it where the link is bound to one, and which provider the
     * end-user is away authorizing with right now.
     *
     * The second is read from [com.sympauthy.business.flow.provider.InteractiveFlowSessionProvider], which the
     * OAuth2 sign-in leg also names — so two steps of one session may each report the provider in flight.
     * That is preferable to a session-level bucket, which would put the value where no step owns it.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val linkProvider = linkProviderManager.fetchLinkProviderOrNull(session)
        return listOf(
            DebugInformation.Text("target_provider_id", linkProvider?.providerId),
            DebugInformation.Text("target_subject", linkProvider?.subject),
            DebugInformation.Text(
                "authorizing_provider_id",
                providerManager.fetchProviderOrNull(session)?.providerId
            )
        )
    }
}
