package com.sympauthy.business.flow.step.consent

import com.sympauthy.business.client.Client
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentEntity
import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentRepository
import com.sympauthy.platform.isRowAlreadyThere
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager of the [com.sympauthy.business.flow.InteractiveFlowStep.CONSENT] step: which scopes its page asks the
 * end-user about, and the record of what they accepted there, read and written by this manager alone.
 */
@Singleton
class ConsentInteractiveFlowStepManager(
    @Inject private val consentManager: ConsentManager,
    @Inject private val consentRepository: InteractiveFlowSessionStepConsentRepository,
    @Inject private val consentMapper: InteractiveFlowSessionStepConsentMapper,
) {

    /**
     * Return the scopes the consent page asks the account identified by [userId] about, for the authorization [oauth2]
     * of [client], or an empty list where it asks nothing and the page is not shown.
     *
     * Every consentable scope [oauth2] asks for where its request carried `prompt=consent`, those already consented
     * included. Otherwise none where [client] does not [ask for consent][Client.asksConsent], and else those the
     * account did not accept on the page before, in the consent [client] acts under: a scope consented automatically
     * is asked again. `offline_access` is never among them, being granted on the request alone; see
     * `docs/design/claims.md`.
     */
    suspend fun listScopesToAsk(
        userId: UUID,
        oauth2: InteractiveFlowSessionTypeOAuth2Authorize,
        client: Client
    ): List<String> {
        val consentableScopes = oauth2.consentedScopes.orEmpty()
        if (consentableScopes.isEmpty()) return emptyList()
        if (oauth2.consentPrompted) return consentableScopes
        if (!client.asksConsent) return emptyList()
        val acceptedScopes = consentManager.findActiveConsentOrNull(userId, client)
            ?.userConsentedScopes
            .orEmpty()
            .toSet()
        return consentableScopes.filter { it !in acceptedScopes }
    }

    /**
     * Return the record of what the end-user of [session] accepted on the consent page, or null where they have not
     * accepted, or where the acceptance was taken back.
     */
    suspend fun fetchConsentOrNull(session: InteractiveFlowSession): InteractiveFlowSessionStepConsent? {
        return consentRepository.findBySessionId(session.id)
            ?.let(consentMapper::toInteractiveFlowSessionStepConsent)
    }

    /**
     * Record that the end-user of [session] accepted [askedScopes], the scopes the consent page asks them about now,
     * settling the step. [shownScopes] are the ones the page showed them when they accepted: what is asked now has to
     * be among them, so a scope added since — a consent revoked between the page being shown and accepted — is never
     * recorded as accepted on a page that did not show it. A record already there is replaced, so the scopes it keeps
     * are the ones the page last asked.
     *
     * Throws the recoverable `flow.consent.missing_scopes` where [shownScopes] is null, and the recoverable
     * `flow.consent.scopes_changed` where it leaves out a scope in [askedScopes]: the page asks again.
     */
    suspend fun markAccepted(
        session: OnGoingInteractiveFlowSession,
        askedScopes: List<String>,
        shownScopes: List<String>?
    ): InteractiveFlowSessionStepConsent {
        if (shownScopes == null) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.consent.missing_scopes",
                descriptionId = "description.flow.consent.missing_scopes"
            )
        }
        if (!shownScopes.containsAll(askedScopes)) {
            throw recoverableBusinessExceptionOf(
                detailsId = "flow.consent.scopes_changed",
                descriptionId = "description.flow.consent.scopes_changed"
            )
        }
        val entity = InteractiveFlowSessionStepConsentEntity(
            sessionId = session.id,
            scopes = askedScopes.toTypedArray(),
            acceptedAt = LocalDateTime.now()
        )
        if (updateScopes(entity) == 0) {
            try {
                consentRepository.save(entity)
            } catch (failure: Exception) {
                // A concurrent acceptance created the record first: it is replaced instead.
                if (!failure.isRowAlreadyThere()) throw failure
                updateScopes(entity)
            }
        }
        return consentMapper.toInteractiveFlowSessionStepConsent(entity)
    }

    private suspend fun updateScopes(entity: InteractiveFlowSessionStepConsentEntity): Int =
        consentRepository.updateScopes(entity.sessionId, entity.scopes, entity.acceptedAt)

    /**
     * Take back what the end-user of [session] accepted, so the consent page asks them again. Writes nothing where they
     * accepted nothing.
     */
    suspend fun markWithdrawn(session: OnGoingInteractiveFlowSession) {
        consentRepository.deleteBySessionId(session.id)
    }
}
