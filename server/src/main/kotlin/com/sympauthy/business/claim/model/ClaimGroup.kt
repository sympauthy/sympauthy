package com.sympauthy.business.claim.model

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
 * [id] is in. Its name is read from the display messages under `claim-groups.<id>.name`.
 */
data class DeclaredClaimGroup(override val id: String) : ClaimGroup

/**
 * Every [StandardClaimGroup], then each group [claims] declare in the order they first declare it.
 */
fun claimGroupsOf(claims: Collection<Claim>): List<ClaimGroup> =
    StandardClaimGroup.entries + claims.mapNotNull { it.group as? DeclaredClaimGroup }.distinct()
