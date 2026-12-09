package com.sympauthy.business.flow

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager

/**
 * What the steps of the ongoing [session] share during one walk of them, each read on first use and once for the
 * walk: the authorization's record, its client, and the claims of the account the flow collects.
 *
 * One is opened for one walk of the steps and dropped with it, so steps answering from the same read answer from one
 * read rather than from two that agree. It holds only what a walk never writes between two steps, so a value read once
 * holds for the whole walk, and none is served to the next request. Why a walk carries it is
 * `docs/design/interactive-flow.md`.
 *
 * It keeps [session] as the walk started on it, while each step is asked with the session as the walk has left it.
 * It reads only the session's id, type and account, which no walk changes.
 *
 * It is not safe for concurrent use: a walk asks its steps one at a time.
 */
class InteractiveFlowWalkContext(
    private val session: OnGoingInteractiveFlowSession,
    private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    private val consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager,
) {

    private var oauth2: InteractiveFlowSessionTypeOAuth2Authorize? = null
    private var client: Client? = null
    private var claimsCollectedInFlow: List<CollectedClaim>? = null

    /**
     * Return the record of the authorization [session] runs, as [OAuth2AuthorizeInteractiveFlowTypeManager.fetchOAuth2]
     * answers it.
     */
    suspend fun fetchOAuth2(): InteractiveFlowSessionTypeOAuth2Authorize {
        return oauth2 ?: authorizationManager.fetchOAuth2(session).also { oauth2 = it }
    }

    /**
     * Return the client the authorization [session] runs names, as [OAuth2AuthorizeInteractiveFlowTypeManager.getClient]
     * answers it.
     */
    suspend fun getClient(): Client {
        return client ?: authorizationManager.getClient(fetchOAuth2()).also { client = it }
    }

    /**
     * Return the claims of the account of [session] the flow its authorization's client started collects, given the
     * scopes consented, as [ConsentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow] answers them.
     *
     * Throws the internal `flow.claims.missing_user` for a session holding no account, before anything is read.
     */
    suspend fun findClaimsCollectedInFlow(): List<CollectedClaim> {
        claimsCollectedInFlow?.let { return it }
        val userId = session.userId ?: throw internalBusinessExceptionOf("flow.claims.missing_user")
        return consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
            userId = userId,
            client = getClient(),
            consentedScopes = fetchOAuth2().consentedScopes ?: emptyList()
        ).also { claimsCollectedInFlow = it }
    }
}
