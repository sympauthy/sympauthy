package com.sympauthy.business.collection

import java.time.Duration

/**
 * What one collection accepts: the fields it offers and the order it takes when a caller names none.
 *
 * It is what the capability document is rendered from and what a caller's query string is resolved
 * against, which is what keeps the two in agreement — a field absent here is one the collection refuses
 * and one present is admitted under every operator it lists.
 */
data class CollectionCapabilities(
    val fields: List<CollectionField>,
    /**
     * The order the collection reads in where the caller named none, ahead of the unique key the server
     * appends. It is empty where that unique key is already the whole of the order.
     */
    val defaultSort: List<CollectionSortKey>,
    /**
     * The moment each row happened at and how long the collection keeps a row, on a collection whose rows are
     * events, and null on any other.
     */
    val time: CollectionTime? = null
) {

    /**
     * The fields a caller may filter on.
     */
    val filterFields: List<CollectionField>
        get() = fields.filter { it.operators.isNotEmpty() }

    /**
     * The fields a caller may order on.
     */
    val sortFields: List<CollectionField>
        get() = fields.filter(CollectionField::sortable)

    /**
     * The fields `q` matches against. A collection with none of them cannot answer a `q` at all.
     */
    val searchFields: List<CollectionField>
        get() = fields.filter(CollectionField::searchable)

    fun fieldOrNull(name: String): CollectionField? = fields.firstOrNull { it.name == name }

    /**
     * The field [name] a caller may filter on, or null where the collection declares none — a field it
     * only orders or searches on is as unknown to a filter as one it never declared.
     */
    fun filterFieldOrNull(name: String): CollectionField? =
        fieldOrNull(name)?.takeIf { it.operators.isNotEmpty() }
}

/**
 * The field a collection of events holds the moment of each in, and how long it keeps one.
 *
 * It is what a console draws a time range from: [retention] bounds how far back the collection reaches, and is null
 * where its rows do not expire.
 */
data class CollectionTime(
    val field: CollectionField,
    val retention: Duration?
)
