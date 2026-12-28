package com.sympauthy.business.provider

import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.platform.isStorableText
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Information about the user either:
 * - collected by us as a first party.
 * - collected from a third-party provider.
 *
 * The list of information we can collect is based on the list of information exposed by the
 * [OpenId user info endpoint](https://openid.net/specs/openid-connect-core-1_0.html#UserInfo).
 */
data class RawProviderClaims(
    val subject: String,

    val name: String? = null,
    val givenName: String? = null,
    val familyName: String? = null,
    val middleName: String? = null,
    val nickname: String? = null,

    val preferredUsername: String? = null,
    val profile: String? = null,
    val picture: String? = null,
    val website: String? = null,

    val email: String? = null,
    val emailVerified: Boolean? = null,

    val gender: String? = null,
    val birthdate: LocalDate? = null,

    val zoneinfo: String? = null,
    val locale: String? = null,

    val phoneNumber: String? = null,
    val phoneNumberVerified: Boolean? = null,

    val streetAddress: String? = null,
    val locality: String? = null,
    val region: String? = null,
    val postalCode: String? = null,
    val country: String? = null,

    val updatedAt: LocalDateTime? = null
) {
    init {
        require(isProviderSubject(subject)) { "A provider's subject holds a visible character." }
    }

    /**
     * Return the value of the given [claim] as a string, or null if not available.
     * Returns null for custom claims that have no OpenID Connect equivalent.
     */
    fun getClaimValueOrNull(claim: EnabledClaim): String? = getClaimValueOrNull(claim.id)

    /**
     * Return the value of the claim identified by [claimId] as a string, or null if not available.
     */
    fun getClaimValueOrNull(claimId: String): String? = when (claimId) {
        OpenIdConnectClaimId.SUB -> subject
        OpenIdConnectClaimId.NAME -> name
        OpenIdConnectClaimId.GIVEN_NAME -> givenName
        OpenIdConnectClaimId.FAMILY_NAME -> familyName
        OpenIdConnectClaimId.MIDDLE_NAME -> middleName
        OpenIdConnectClaimId.NICKNAME -> nickname
        OpenIdConnectClaimId.PREFERRED_USERNAME -> preferredUsername
        OpenIdConnectClaimId.PROFILE -> profile
        OpenIdConnectClaimId.PICTURE -> picture
        OpenIdConnectClaimId.WEBSITE -> website
        OpenIdConnectClaimId.EMAIL -> email
        OpenIdConnectClaimId.GENDER -> gender
        OpenIdConnectClaimId.BIRTHDATE -> birthdate?.toString()
        OpenIdConnectClaimId.ZONEINFO -> zoneinfo
        OpenIdConnectClaimId.LOCALE -> locale
        OpenIdConnectClaimId.PHONE_NUMBER -> phoneNumber
        OpenIdConnectClaimId.STREET_ADDRESS -> streetAddress
        OpenIdConnectClaimId.LOCALITY -> locality
        OpenIdConnectClaimId.REGION -> region
        OpenIdConnectClaimId.POSTAL_CODE -> postalCode
        OpenIdConnectClaimId.COUNTRY -> country
        OpenIdConnectClaimId.UPDATED_AT -> updatedAt?.toString()
        else -> null
    }
}

/**
 * Read a claim [value] a provider answered with as a string: a string as it is, a number or a boolean as its text,
 * and `null` for anything else. A list or an object has no text a claim could hold, and the text the JVM gives it
 * would name every person whose answer has the same shape alike.
 *
 * A string that [cannot be stored][isStorableText] is `null` too: a provider link keeps the claims it answered
 * with, and a claim submitted with that string would be refused.
 */
fun providerClaimStringOrNull(value: Any?): String? = when (value) {
    is String -> value.takeIf(::isStorableText)
    is Number, is Boolean -> value.toString()
    else -> null
}

/**
 * Whether [text] can be the subject of a provider's answer: it holds a character that is neither whitespace, a control
 * character nor a format character such as a zero-width space. A subject identifies the person the provider answers
 * about, and one with nothing visible in it names everyone answered that way alike.
 */
fun isProviderSubject(text: String): Boolean = text.any {
    !it.isWhitespace() && !it.isISOControl() && it.category != CharCategory.FORMAT
}

/**
 * Read the subject a provider answered with: a string or a number as [providerClaimStringOrNull] reads it, and `null`
 * for anything else and for text that [isProviderSubject] refuses. A boolean is no subject: its two values name
 * everyone answered with either alike.
 */
fun providerClaimSubjectOrNull(value: Any?): String? {
    if (value is Boolean) return null
    return providerClaimStringOrNull(value)?.takeIf(::isProviderSubject)
}

/**
 * Read a claim [value] a provider answered with as a boolean, `null` for anything but a JSON boolean.
 */
fun providerClaimBooleanOrNull(value: Any?): Boolean? = value as? Boolean

/**
 * Read a claim [value] a provider answered with as an ISO 8601 date, `null` for anything else.
 */
fun providerClaimDateOrNull(value: Any?): LocalDate? {
    val text = providerClaimStringOrNull(value) ?: return null
    return try {
        LocalDate.parse(text, DateTimeFormatter.ISO_DATE)
    } catch (_: DateTimeParseException) {
        null
    }
}

/**
 * Read a claim [value] a provider answered with as OpenID Connect Core §5.1 defines `updated_at`, a JSON number of
 * seconds since the epoch, `null` for anything else and for a number outside the range of a date.
 */
fun providerClaimEpochSecondsOrNull(value: Any?): LocalDateTime? {
    val epochSeconds = (value as? Number)?.toLong() ?: return null
    return try {
        LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.of("UTC"))
    } catch (_: DateTimeException) {
        null
    }
}
