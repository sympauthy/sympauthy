package com.sympauthy.business.collection

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.AudienceManager
import com.sympauthy.business.client.CLIENT_FIELD_KEY
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.collection.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.CollectionFieldType.STRING
import com.sympauthy.business.collection.CollectionFieldType.UUID
import com.sympauthy.business.consent.Consent
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.user.User
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Manager responsible for reading the consents a user granted.
 */
@Singleton
class ConsentCollectionManager(
    @Inject private val consentManager: ConsentManager,
    @Inject private val audienceManager: AudienceManager,
    @Inject private val clientManager: ClientManager
) {

    /**
     * What this collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = fields().capabilities

    /**
     * Read the page [pageParams] names of the consents the [user] has granted and not
     * revoked that [criteria] keep, of both kinds, each with the client whose authorization request last updated it
     * and, for a consent given to a third-party client, that client.
     */
    suspend fun listUserConsents(
        user: User,
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<ConsentWithClient> {
        val page = fields().page(
            items = consentManager.findActiveConsentsByUser(user.id),
            criteria = criteria,
            pageParams = pageParams
        )
        val clients = clientManager.getClientReferences(
            page.items.flatMap { listOfNotNull(it.promptedByClientId, it.clientId) }.distinct()
        )
        return page.map { consent ->
            ConsentWithClient(
                consent = consent,
                client = consent.clientId?.let(clients::getValue),
                promptedByClient = clients.getValue(consent.promptedByClientId)
            )
        }
    }

    /**
     * The fields this collection offers, ending on the consent identifier, which is unique by
     * construction — and which is therefore not one a caller may order by.
     *
     * A consent carries several scopes, so `scope` is satisfied by any of them: a caller asking for
     * the consents covering one scope means the ones holding it among the rest.
     */
    private suspend fun fields(): CollectionFields<Consent> = collectionFields(
        uniqueKey = compareBy(Consent::id)
    ) {
        field("id", UUID, key = "fields.consent_id", read = Consent::id)
        enumeration(
            name = "audience_id",
            values = fieldValues("fields.audience_id", audienceManager.listAudiences().map(Audience::id)),
            sortable = true,
            read = Consent::audienceId
        )
        enumeration(
            name = "prompted_by_client",
            key = CLIENT_FIELD_KEY,
            values = clientManager.getClientFieldValues(consentManager.listPromptedByClientIds()),
            sortable = true,
            read = Consent::promptedByClientId
        )
        field("scope", STRING, key = "fields.scope", searchable = true, read = Consent::scopes)
        field("consented_at", DATE_TIME, sortable = true, read = Consent::consentedAt)
        defaultSort("consented_at")
    }

    /**
     * One consent of the collection, with the third-party client it was given to, null for an audience's, and the
     * client whose authorization request last updated it.
     */
    data class ConsentWithClient(
        val consent: Consent,
        val client: ClientReference?,
        val promptedByClient: ClientReference
    )
}
