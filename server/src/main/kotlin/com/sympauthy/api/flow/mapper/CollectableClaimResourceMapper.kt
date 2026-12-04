package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.CollectableClaimResource
import com.sympauthy.business.claim.model.ClaimGroup
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.platform.server.DisplayMessages
import com.sympauthy.platform.util.wireName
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
        lockedClaims: List<LockedClaim> = emptyList()
    ): List<CollectableClaimResource> {
        val lockedClaimsById = lockedClaims.associateBy { it.claim.id }
        return claims.map { toResource(it, locale, lockedClaimsById[it.id]) }
    }

    fun toResource(claim: EnabledClaim, locale: Locale, lockedClaim: LockedClaim? = null): CollectableClaimResource =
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
            value = lockedClaim?.value
        )

    /**
     * The name [group] is shown under, in [locale], where the deployment declared it, and null for a
     * standard group, which the flow names itself.
     */
    private fun toGroupName(group: ClaimGroup?, locale: Locale): String? = (group as? DeclaredClaimGroup)?.let {
        displayMessageSource.getMessage("claim-groups.${it.id}.name", it.id, locale)
    }
}
