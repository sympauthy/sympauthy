package com.sympauthy.api.flow.step.claims

import com.sympauthy.api.flow.mapper.CollectableClaimResourceMapper
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.invitation.model.ProposedClaim
import com.sympauthy.business.provider.model.ProviderUserInfo
import com.sympauthy.platform.server.DisplayMessages
import com.sympauthy.platform.util.wireName
import io.micronaut.context.MessageSource
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.net.URI
import java.util.*

@Singleton
class ClaimsResourceMapper(
    @Inject @param:DisplayMessages private val displayMessageSource: MessageSource,
    @Inject private val collectableClaimMapper: CollectableClaimResourceMapper
) {

    fun toResource(
        collectableClaims: List<EnabledClaim>,
        collectedClaims: List<CollectedClaim>,
        providerUserInfoList: List<ProviderUserInfo>,
        cancelUrl: String?,
        backUrl: String?,
        locale: Locale,
        lockedClaims: List<LockedClaim> = emptyList(),
        proposedClaims: List<ProposedClaim> = emptyList()
    ): ClaimsFlowResource {
        val collectedByClaimId = collectedClaims.associateBy { it.claim.id }
        val lockedClaimIds = lockedClaims.map { it.claim.id }.toSet()
        val proposedValueByClaimId = proposedClaims.associate { it.claim.id to it.value }
        val sortedProviderUserInfoList = providerUserInfoList.sortedByDescending { it.changeDate }
        return ClaimsFlowResource(
            claims = collectableClaims.map { claim ->
                toResource(
                    claim = claim,
                    collectedClaim = collectedByClaimId[claim.id],
                    sortedProviderUserInfoList = sortedProviderUserInfoList,
                    locked = claim.id in lockedClaimIds,
                    proposedValue = proposedValueByClaimId[claim.id],
                    locale = locale
                )
            },
            cancelUrl = cancelUrl,
            backUrl = backUrl
        )
    }

    fun toResource(redirectUri: URI): ClaimsFlowResource {
        return ClaimsFlowResource(
            redirectUrl = redirectUri.toString()
        )
    }

    private fun toResource(
        claim: EnabledClaim,
        collectedClaim: CollectedClaim?,
        sortedProviderUserInfoList: List<ProviderUserInfo>,
        locked: Boolean,
        proposedValue: Any?,
        locale: Locale
    ): ClaimValueResource {
        // A locked claim holds the invitation's value, so a provider's is no default the end-user could take.
        // Otherwise a provider's value wins over the one the invitation proposes, as docs/design/claims.md has it.
        val suggestedValue = if (locked) {
            null
        } else {
            sortedProviderUserInfoList.firstNotNullOfOrNull { it.userInfo.getClaimValueOrNull(claim) }
                ?: proposedValue
        }
        return ClaimValueResource(
            id = claim.id,
            required = claim.required,
            name = displayMessageSource.getMessage("claims.${claim.id}.name", claim.id, locale),
            hint = displayMessageSource.getMessage("claims.${claim.id}.hint", locale)
                .filter { it.isNotBlank() }
                .orElse(null),
            type = claim.dataType.wireName,
            group = claim.group?.id,
            groupName = collectableClaimMapper.toGroupName(claim.group, locale),
            collected = collectedClaim != null,
            value = collectedClaim?.value,
            suggestedValue = suggestedValue,
            locked = locked
        )
    }
}
