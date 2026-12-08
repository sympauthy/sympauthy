package com.sympauthy.api.openid

import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.GeneratedClaimsManager
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.claim.StandardClaimGroup
import com.sympauthy.business.claim.encodedValue
import jakarta.inject.Singleton
import java.util.*

@Singleton
class UserInfoResourceMapper(
    private val generatedClaimsManager: GeneratedClaimsManager
) {

    /**
     * The `/userinfo` answer for [userId], built from the [claims] a caller may read.
     *
     * A claim the deployment does not publish in `/userinfo` is left out, whatever the ACL that let the
     * caller read it: this narrows what it is handed and permits nothing it was refused.
     *
     * [requestedClaims] is what the `claims` request parameter of the authorization behind the access
     * token named, and it adds a claim whose `published-in-when-requested` opened this channel to a
     * request. It never adds one the caller was handed no row for, so the ACL and the audience are
     * already settled by the time it is asked.
     *
     * A `<claim>_verified` companion is answered beside the claim it answers for and is false where that
     * value is unverified, which is what the id token claims for the same account — a client reading one
     * endpoint and then the other is owed the same shape from both.
     *
     * A standard claim is read the way every place encodes it, as the type the deployment declared. One
     * declared under a type its property cannot carry — a `number` `gender`, a `json` `email` — leaves the
     * property empty and is published under the same name among the additional claims, rather than left out
     * or read as a type it does not hold.
     */
    suspend fun toResource(
        userId: UUID,
        claims: List<CollectedClaim>,
        requestedClaims: RequestedClaims = RequestedClaims.NONE
    ): UserInfoResource {
        val publishedClaims = claims.filter {
            it.claim.isPublishedIn(ClaimPublicationPlace.USERINFO, requestedClaims)
        }
        val claimById = publishedClaims.associateBy { it.claim.id }
        val addressClaims = publishedClaims.filter { it.claim.group == StandardClaimGroup.ADDRESS }
        val retypedClaims = mutableMapOf<String, Any>()

        return UserInfoResource(
            sub = generatedClaimsManager.computeSubject(userId),
            name = claimById.declaredOrNull(OpenIdConnectClaimId.NAME, retypedClaims),
            givenName = claimById.declaredOrNull(OpenIdConnectClaimId.GIVEN_NAME, retypedClaims),
            familyName = claimById.declaredOrNull(OpenIdConnectClaimId.FAMILY_NAME, retypedClaims),
            middleName = claimById.declaredOrNull(OpenIdConnectClaimId.MIDDLE_NAME, retypedClaims),
            nickname = claimById.declaredOrNull(OpenIdConnectClaimId.NICKNAME, retypedClaims),
            preferredUsername = claimById.declaredOrNull(OpenIdConnectClaimId.PREFERRED_USERNAME, retypedClaims),
            profile = claimById.declaredOrNull(OpenIdConnectClaimId.PROFILE, retypedClaims),
            picture = claimById.declaredOrNull(OpenIdConnectClaimId.PICTURE, retypedClaims),
            website = claimById.declaredOrNull(OpenIdConnectClaimId.WEBSITE, retypedClaims),
            email = claimById.declaredOrNull(OpenIdConnectClaimId.EMAIL, retypedClaims),
            emailVerified = claimById[OpenIdConnectClaimId.EMAIL]?.let { it.verified ?: false },
            gender = claimById.declaredOrNull(OpenIdConnectClaimId.GENDER, retypedClaims),
            birthdate = claimById.declaredOrNull(OpenIdConnectClaimId.BIRTHDATE, retypedClaims),
            zoneinfo = claimById.declaredOrNull(OpenIdConnectClaimId.ZONEINFO, retypedClaims),
            locale = claimById.declaredOrNull(OpenIdConnectClaimId.LOCALE, retypedClaims),
            phoneNumber = claimById.declaredOrNull(OpenIdConnectClaimId.PHONE_NUMBER, retypedClaims),
            phoneNumberVerified = claimById[OpenIdConnectClaimId.PHONE_NUMBER]?.let { it.verified ?: false },
            address = toAddressResource(addressClaims),
            updatedAt = generatedClaimsManager.computeUpdatedAt(userId),
            // Last, so every standard claim the properties above turned away is in it.
            additionalClaims = toAdditionalClaims(publishedClaims) + retypedClaims
        )
    }

    /**
     * The value of the standard claim [claimId] as its declared property carries it, or null where it is
     * not published or holds no value — and where it is declared under a type the property cannot carry,
     * in which case its value is put in [retypedClaims] under [claimId] instead.
     */
    private inline fun <reified T : Any> Map<String, CollectedClaim>.declaredOrNull(
        claimId: String,
        retypedClaims: MutableMap<String, Any>
    ): T? {
        val value = this[claimId]?.encodedValue ?: return null
        if (value is T) return value
        retypedClaims[claimId] = value
        return null
    }

    /**
     * The [claims] this resource declares no property for, as the JSON properties they are published as.
     *
     * Every claim of the specification has a declared property of its own, so what is left is a deployment's
     * own, as the type it declared — and one carrying a `<claim>_verified` companion publishes it beside the
     * value it answers for, the way the declared properties above do. A claim whose value was deleted
     * publishes neither.
     *
     * A name [UserInfoResource] declares itself is left out rather than written twice, however a claim or a
     * companion comes to carry one. The declared property is the one the contract promises, and the
     * catch-all is what fills the space around it.
     */
    private fun toAdditionalClaims(claims: List<CollectedClaim>): Map<String, Any> {
        val additionalClaims = mutableMapOf<String, Any>()
        claims.forEach { collectedClaim ->
            val value = collectedClaim.encodedValue ?: return@forEach
            additionalClaims.putUndeclared(collectedClaim.claim.id, value)
            collectedClaim.claim.verifiedId?.let {
                additionalClaims.putUndeclared(it, collectedClaim.verified ?: false)
            }
        }
        return additionalClaims
    }

    private fun MutableMap<String, Any>.putUndeclared(name: String, value: Any) {
        if (name !in UserInfoResource.DECLARED_PROPERTIES) {
            this[name] = value
        }
    }

    /**
     * The `address` object OpenID Connect Core §5.1.1 defines, assembled from the [addressClaims] of the
     * group, or null where none of them carries a value. Every member of that object is a string under
     * §5.1.1 whatever type the claim behind it was configured as, so a component is rendered into one
     * rather than left out — a `postal_code` configured as a number belongs in the object, and in the
     * `formatted` line, as much as one configured as a string.
     */
    private fun toAddressResource(addressClaims: List<CollectedClaim>): AddressResource? {
        if (addressClaims.isEmpty()) return null
        val addressById = addressClaims.associate { it.claim.id to it.value?.toString() }
        if (addressById.values.all { it == null }) return null

        val streetAddress = addressById[OpenIdConnectClaimId.STREET_ADDRESS]
        val locality = addressById[OpenIdConnectClaimId.LOCALITY]
        val region = addressById[OpenIdConnectClaimId.REGION]
        val postalCode = addressById[OpenIdConnectClaimId.POSTAL_CODE]
        val country = addressById[OpenIdConnectClaimId.COUNTRY]

        val formatted = listOfNotNull(
            streetAddress,
            listOfNotNull(locality, region, postalCode)
                .joinToString(", ")
                .ifBlank { null },
            country
        ).joinToString("\n").ifBlank { null }

        return AddressResource(
            formatted = formatted,
            streetAddress = streetAddress,
            locality = locality,
            region = region,
            postalCode = postalCode,
            country = country
        )
    }
}
