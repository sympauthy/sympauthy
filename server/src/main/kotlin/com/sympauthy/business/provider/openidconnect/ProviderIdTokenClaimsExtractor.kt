package com.sympauthy.business.provider.openidconnect

import com.nimbusds.jwt.SignedJWT
import com.sympauthy.business.claim.OpenIdConnectClaimId.ADDRESS
import com.sympauthy.business.claim.OpenIdConnectClaimId.AUTH_TIME
import com.sympauthy.business.claim.OpenIdConnectClaimId.BIRTHDATE
import com.sympauthy.business.claim.OpenIdConnectClaimId.COUNTRY
import com.sympauthy.business.claim.OpenIdConnectClaimId.EMAIL
import com.sympauthy.business.claim.OpenIdConnectClaimId.EMAIL_VERIFIED
import com.sympauthy.business.claim.OpenIdConnectClaimId.FAMILY_NAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.GENDER
import com.sympauthy.business.claim.OpenIdConnectClaimId.GIVEN_NAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.LOCALE
import com.sympauthy.business.claim.OpenIdConnectClaimId.LOCALITY
import com.sympauthy.business.claim.OpenIdConnectClaimId.MIDDLE_NAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.NAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.NICKNAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.PHONE_NUMBER
import com.sympauthy.business.claim.OpenIdConnectClaimId.PHONE_NUMBER_VERIFIED
import com.sympauthy.business.claim.OpenIdConnectClaimId.PICTURE
import com.sympauthy.business.claim.OpenIdConnectClaimId.POSTAL_CODE
import com.sympauthy.business.claim.OpenIdConnectClaimId.PREFERRED_USERNAME
import com.sympauthy.business.claim.OpenIdConnectClaimId.PROFILE
import com.sympauthy.business.claim.OpenIdConnectClaimId.REGION
import com.sympauthy.business.claim.OpenIdConnectClaimId.STREET_ADDRESS
import com.sympauthy.business.claim.OpenIdConnectClaimId.SUB
import com.sympauthy.business.claim.OpenIdConnectClaimId.UPDATED_AT
import com.sympauthy.business.claim.OpenIdConnectClaimId.WEBSITE
import com.sympauthy.business.claim.OpenIdConnectClaimId.ZONEINFO
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.provider.providerClaimBooleanOrNull
import com.sympauthy.business.provider.providerClaimDateOrNull
import com.sympauthy.business.provider.providerClaimEpochSecondsOrNull
import com.sympauthy.business.provider.providerClaimStringOrNull
import com.sympauthy.business.provider.providerClaimSubjectOrNull
import jakarta.inject.Singleton
import java.text.ParseException
import java.time.LocalDateTime
import java.time.ZoneOffset

@Singleton
class ProviderIdTokenClaimsExtractor {

    /**
     * Decode the payload of an ID token JWT without verifying its signature.
     * Used when an OAuth2 provider unexpectedly returns an ID token but we have no JWKS to validate against.
     *
     * Throws `provider.openid_connect.invalid_id_token` naming [providerId] where [idTokenRaw] is not a JWS
     * carrying a JSON object, as an opaque, an encrypted or an unsecured token is not.
     */
    fun decodeClaimsWithoutValidation(providerId: String, idTokenRaw: String): Map<String, Any?> {
        return try {
            SignedJWT.parse(idTokenRaw).jwtClaimsSet.claims
        } catch (e: ParseException) {
            throw internalBusinessExceptionOf(
                "provider.openid_connect.invalid_id_token", e,
                "providerId" to providerId,
                "reason" to (e.message ?: "unknown")
            )
        }
    }

    /**
     * Map the claims of an ID token the provider [providerId] issued to [RawProviderClaims], a claim set to `null`
     * read as one the token does not carry.
     *
     * Throws `provider.user_info.missing_subject` where `sub` is absent, or holds nothing [providerClaimSubjectOrNull]
     * reads as a subject.
     */
    @Suppress("UNCHECKED_CAST")
    fun extractClaims(providerId: String, idTokenClaims: Map<String, Any?>): RawProviderClaims {
        val subject = providerClaimSubjectOrNull(idTokenClaims[SUB])
            ?: throw internalBusinessExceptionOf(
                "provider.user_info.missing_subject",
                "providerId" to providerId
            )

        val addressClaims = idTokenClaims[ADDRESS] as? Map<String, Any>

        return RawProviderClaims(
            subject = subject,
            name = providerClaimStringOrNull(idTokenClaims[NAME]),
            givenName = providerClaimStringOrNull(idTokenClaims[GIVEN_NAME]),
            familyName = providerClaimStringOrNull(idTokenClaims[FAMILY_NAME]),
            middleName = providerClaimStringOrNull(idTokenClaims[MIDDLE_NAME]),
            nickname = providerClaimStringOrNull(idTokenClaims[NICKNAME]),
            preferredUsername = providerClaimStringOrNull(idTokenClaims[PREFERRED_USERNAME]),
            profile = providerClaimStringOrNull(idTokenClaims[PROFILE]),
            picture = providerClaimStringOrNull(idTokenClaims[PICTURE]),
            website = providerClaimStringOrNull(idTokenClaims[WEBSITE]),
            email = providerClaimStringOrNull(idTokenClaims[EMAIL]),
            emailVerified = providerClaimBooleanOrNull(idTokenClaims[EMAIL_VERIFIED]),
            gender = providerClaimStringOrNull(idTokenClaims[GENDER]),
            birthdate = providerClaimDateOrNull(idTokenClaims[BIRTHDATE]),
            zoneinfo = providerClaimStringOrNull(idTokenClaims[ZONEINFO]),
            locale = providerClaimStringOrNull(idTokenClaims[LOCALE]),
            phoneNumber = providerClaimStringOrNull(idTokenClaims[PHONE_NUMBER]),
            phoneNumberVerified = providerClaimBooleanOrNull(idTokenClaims[PHONE_NUMBER_VERIFIED]),
            streetAddress = providerClaimStringOrNull(addressClaims?.get(STREET_ADDRESS)),
            locality = providerClaimStringOrNull(addressClaims?.get(LOCALITY)),
            region = providerClaimStringOrNull(addressClaims?.get(REGION)),
            postalCode = providerClaimStringOrNull(addressClaims?.get(POSTAL_CODE)),
            country = providerClaimStringOrNull(addressClaims?.get(COUNTRY)),
            updatedAt = providerClaimEpochSecondsOrNull(idTokenClaims[UPDATED_AT])
        )
    }

    /**
     * Return when the person authenticated at the provider, as the `auth_time` of [idTokenClaims] states it,
     * OpenID Connect Core §2: a number of seconds since the epoch. Null where the claims carry none, or carry one
     * that is not a number, is not after the epoch or names no representable moment: no provider authenticated
     * anybody then, so such a value says nothing of when they did.
     */
    fun extractAuthenticationDateOrNull(idTokenClaims: Map<String, Any?>): LocalDateTime? {
        return providerClaimEpochSecondsOrNull(idTokenClaims[AUTH_TIME])
            ?.takeIf { it.isAfter(LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC)) }
    }
}
