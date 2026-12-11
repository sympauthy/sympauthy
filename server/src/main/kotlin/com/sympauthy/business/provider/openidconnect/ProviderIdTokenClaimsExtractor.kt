package com.sympauthy.business.provider.openidconnect

import com.nimbusds.jwt.SignedJWT
import com.sympauthy.business.claim.OpenIdConnectClaimId.ADDRESS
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
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.provider.RawProviderClaims
import jakarta.inject.Singleton
import java.text.ParseException
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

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
     */
    @Suppress("UNCHECKED_CAST")
    fun extractClaims(providerId: String, idTokenClaims: Map<String, Any?>): RawProviderClaims {
        val subject = idTokenClaims[SUB]?.toString()
            ?: throw businessExceptionOf(
                "provider.user_info.missing_subject",
                "providerId" to providerId
            )

        val addressClaims = idTokenClaims[ADDRESS] as? Map<String, Any>

        return RawProviderClaims(
            subject = subject,
            name = idTokenClaims[NAME]?.toString(),
            givenName = idTokenClaims[GIVEN_NAME]?.toString(),
            familyName = idTokenClaims[FAMILY_NAME]?.toString(),
            middleName = idTokenClaims[MIDDLE_NAME]?.toString(),
            nickname = idTokenClaims[NICKNAME]?.toString(),
            preferredUsername = idTokenClaims[PREFERRED_USERNAME]?.toString(),
            profile = idTokenClaims[PROFILE]?.toString(),
            picture = idTokenClaims[PICTURE]?.toString(),
            website = idTokenClaims[WEBSITE]?.toString(),
            email = idTokenClaims[EMAIL]?.toString(),
            emailVerified = (idTokenClaims[EMAIL_VERIFIED] as? Boolean),
            gender = idTokenClaims[GENDER]?.toString(),
            birthdate = idTokenClaims[BIRTHDATE]?.toString()?.let { parseDateOrNull(it) },
            zoneinfo = idTokenClaims[ZONEINFO]?.toString(),
            locale = idTokenClaims[LOCALE]?.toString(),
            phoneNumber = idTokenClaims[PHONE_NUMBER]?.toString(),
            phoneNumberVerified = (idTokenClaims[PHONE_NUMBER_VERIFIED] as? Boolean),
            streetAddress = addressClaims?.get(STREET_ADDRESS)?.toString(),
            locality = addressClaims?.get(LOCALITY)?.toString(),
            region = addressClaims?.get(REGION)?.toString(),
            postalCode = addressClaims?.get(POSTAL_CODE)?.toString(),
            country = addressClaims?.get(COUNTRY)?.toString(),
            updatedAt = (idTokenClaims[UPDATED_AT] as? Number)?.toLong()?.let { parseDateTimeOrNull(it) }
        )
    }

    private fun parseDateOrNull(value: String): LocalDate? {
        return try {
            LocalDate.parse(value, DateTimeFormatter.ISO_DATE)
        } catch (e: DateTimeParseException) {
            null
        }
    }

    private fun parseDateTimeOrNull(epochSeconds: Long): LocalDateTime? {
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.of("UTC"))
        } catch (_: DateTimeException) {
            null
        }
    }
}
