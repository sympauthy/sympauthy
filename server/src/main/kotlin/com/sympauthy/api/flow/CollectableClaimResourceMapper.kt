package com.sympauthy.api.flow

import com.sympauthy.business.claim.ClaimGroup
import com.sympauthy.business.claim.DeclaredClaimGroup
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.invitation.LockedClaim
import com.sympauthy.business.invitation.ProposedClaim
import com.sympauthy.platform.server.DisplayMessages
import com.sympauthy.platform.wireName
import io.micronaut.context.MessageSource
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.Locale

@Singleton
class CollectableClaimResourceMapper(
    @Inject @param:DisplayMessages private val displayMessageSource: MessageSource
) {

    fun toResources(
        claims: List<EnabledClaim>,
        locale: Locale,
        lockedClaims: List<LockedClaim> = emptyList(),
        proposedClaims: List<ProposedClaim> = emptyList()
    ): List<CollectableClaimResource> {
        val lockedClaimsById = lockedClaims.associateBy { it.claim.id }
        val proposedClaimsById = proposedClaims.associateBy { it.claim.id }
        return claims.map { toResource(it, locale, lockedClaimsById[it.id], proposedClaimsById[it.id]) }
    }

    fun toResource(
        claim: EnabledClaim,
        locale: Locale,
        lockedClaim: LockedClaim? = null,
        proposedClaim: ProposedClaim? = null
    ): CollectableClaimResource =
        CollectableClaimResource(
            id = claim.id,
            required = claim.required,
            name = displayMessageSource.getMessage("claims.${claim.id}.name", claim.id, locale),
            hint = displayMessageSource.getMessage("claims.${claim.id}.hint", locale)
                .filter { it.isNotBlank() }
                .orElse(null),
            group = claim.group?.id,
            groupName = toGroupName(claim.group, locale),
            type = claim.dataType.wireName,
            locked = lockedClaim != null,
            value = lockedClaim?.value,
            suggestedValue = proposedClaim?.value
        )

    /**
     * The name [group] is shown under, in [locale], where the deployment declared it, and null for a
     * standard group, which the flow names itself.
     */
    fun toGroupName(group: ClaimGroup?, locale: Locale): String? = (group as? DeclaredClaimGroup)?.let {
        displayMessageSource.getMessage("${it.key}.name", it.id, locale)
    }
}
