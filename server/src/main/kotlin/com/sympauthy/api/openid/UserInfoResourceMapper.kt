package com.sympauthy.api.openid

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.claim.ClaimAclTokenDoors
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.claim.publishedMembers
import jakarta.inject.Singleton
import java.util.*

@Singleton
class UserInfoResourceMapper(
    private val generatedClaimsManager: GeneratedClaimsManager
) {

    /**
     * The `/userinfo` answer for [userId], built from the [claims] the person may read through an access token
     * issued for the [audience], through [doors]. `updated_at` is answered through the same [doors].
     *
     * A claim the deployment does not publish in `/userinfo` is left out, whatever the ACL that let the
     * caller read it: this narrows what it is handed and permits nothing it was refused.
     *
     * [requestedClaims] is what the `claims` request parameter of the authorization behind the access
     * token named, and it adds a claim whose `published-in-when-requested` opened this channel to a
     * request. It never adds one the caller was handed no row for, so the ACL and the audience are
     * already settled by the time it is asked.
     *
     * What is left is published in the wire form every place shares, so a claim the id token carries is
     * answered here under the same name and as the same type. What each place leaves out differs: this
     * endpoint reserves only the members [UserInfoResource] declares.
     */
    suspend fun toResource(
        userId: UUID,
        audience: Audience,
        doors: ClaimAclTokenDoors,
        claims: List<CollectedClaim>,
        requestedClaims: RequestedClaims = RequestedClaims.NONE
    ): UserInfoResource {
        val publishedClaims = claims.filter {
            it.claim.isPublishedIn(ClaimPublicationPlace.USERINFO, requestedClaims)
        }
        return UserInfoResource(
            sub = generatedClaimsManager.computeSubject(userId),
            updatedAt = generatedClaimsManager.computeUpdatedAtReadableByPerson(userId, audience, doors),
            claims = publishedClaims.publishedMembers(reserved = UserInfoResource.DECLARED_MEMBERS)
        )
    }
}
