package com.sympauthy.business.claim.model

import com.sympauthy.business.collection.model.CollectionFieldValue
import com.sympauthy.platform.util.wireName

/**
 * A group of related claims, organizing the claims a person is shown when the flow collects them: one
 * of the [StandardClaimGroup] the flow names itself, or a [DeclaredClaimGroup] a deployment named.
 *
 * Only [StandardClaimGroup.ADDRESS] changes how a claim is published; see `docs/design/claims.md`.
 */
sealed interface ClaimGroup {
    /**
     * Identifier the group is configured and published under.
     */
    val id: String
}

/**
 * A group the flow draws in an order and wording of its own, so this server sends it no name.
 */
enum class StandardClaimGroup : ClaimGroup {
    IDENTITY,
    ABOUT,
    CONTACT,
    LINKS,
    ADDRESS,
    LOCALE;

    override val id: String get() = wireName
}

/**
 * A group a deployment declares by naming it in a claim's `group`, which every claim naming the same
 * [id] is in.
 */
data class DeclaredClaimGroup(override val id: String) : ClaimGroup {
    /**
     * Identifier the group's name is displayed under, `claim-groups.<id>`, wherever it is shown.
     */
    val key: String get() = "claim-groups.$id"
}

/**
 * The display key every collection field over claim groups is named under.
 */
const val CLAIM_GROUP_FIELD_KEY = "fields.claim_group"

/**
 * Return the values of a collection field over claim groups: every [StandardClaimGroup], then each group
 * [claims] declare in the order they first declare it.
 *
 * A standard group is named under `fields.claim_group` and its identifier, and a declared one under its
 * own [DeclaredClaimGroup.key], so a deployment that named it for the flow has named it here too.
 */
fun claimGroupFieldValues(claims: Collection<Claim>): List<CollectionFieldValue> =
    StandardClaimGroup.entries.map { CollectionFieldValue(it.id, "$CLAIM_GROUP_FIELD_KEY.${it.id}") } +
        claims.mapNotNull { it.group as? DeclaredClaimGroup }.distinct().map { CollectionFieldValue(it.id, it.key) }
