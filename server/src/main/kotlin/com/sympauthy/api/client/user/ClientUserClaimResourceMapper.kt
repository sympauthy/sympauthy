package com.sympauthy.api.client.user

import com.sympauthy.business.claim.model.CollectedClaim
import jakarta.inject.Singleton
import java.util.*

/**
 * Maps collected claims to [ClientUserClaimResource].
 */
@Singleton
class ClientUserClaimResourceMapper {

    fun toResource(
        userId: UUID,
        collectedClaims: List<CollectedClaim>,
        generatedClaimValues: Map<String, Any?> = emptyMap()
    ): ClientUserClaimResource {
        val claimsMap = collectedClaims.associate { it.claim.id to it.value } + generatedClaimValues
        return ClientUserClaimResource(
            userId = userId,
            claims = claimsMap
        )
    }
}
