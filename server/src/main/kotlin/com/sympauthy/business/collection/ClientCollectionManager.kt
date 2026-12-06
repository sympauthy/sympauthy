package com.sympauthy.business.collection

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.AudienceManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.collection.CollectionFieldType.BOOLEAN
import com.sympauthy.business.collection.CollectionFieldType.STRING
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Manager responsible for reading the clients this deployment configured.
 *
 * The clients are configuration held in memory, so a page of them is a slice of a list rather than
 * a query.
 */
@Singleton
class ClientCollectionManager(
    @Inject private val clientManager: ClientManager,
    @Inject private val audienceManager: AudienceManager
) {

    /**
     * What this collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = fields().capabilities

    /**
     * Read the page [pageParams] names of the configured clients [criteria] keep.
     */
    suspend fun listClients(
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<Client> = fields().page(clientManager.listClients(), criteria, pageParams)

    /**
     * The fields this collection offers, ending on the client identifier, which is unique by
     * construction — and which is therefore not one a caller may order by.
     */
    private suspend fun fields(): CollectionFields<Client> = collectionFields(
        uniqueKey = compareBy(Client::id)
    ) {
        field("id", STRING, key = "fields.client_id", searchable = true, read = Client::id)
        enumeration(
            name = "audience_id",
            values = fieldValues("fields.audience_id", audienceManager.listAudiences().map(Audience::id)),
            sortable = true
        ) { it.audience.id }
        field("public", BOOLEAN, sortable = true, read = Client::public)
    }
}
