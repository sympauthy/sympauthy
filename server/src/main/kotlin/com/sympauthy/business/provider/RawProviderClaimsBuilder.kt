package com.sympauthy.business.provider

import com.jayway.jsonpath.DocumentContext
import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.PathNotFoundException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.provider.ProviderUserInfoPathKey.*
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

class RawProviderClaimsBuilder {
    var subject: String? = null
    var name: String? = null
    var givenName: String? = null
    var familyName: String? = null
    var middleName: String? = null
    var nickname: String? = null
    var preferredUsername: String? = null
    var profile: String? = null
    var picture: String? = null
    var website: String? = null
    var email: String? = null
    var emailVerified: Boolean? = null
    var gender: String? = null
    var birthdate: LocalDate? = null
    var zoneinfo: String? = null
    var locale: String? = null
    var phoneNumber: String? = null
    var phoneNumberVerified: Boolean? = null
    var streetAddress: String? = null
    var locality: String? = null
    var region: String? = null
    var postalCode: String? = null
    var country: String? = null
    var updatedAt: LocalDateTime? = null

    fun withUserInfo(
        document: DocumentContext,
        pathKey: ProviderUserInfoPathKey,
        path: JsonPath
    ): RawProviderClaimsBuilder {
        when (pathKey) {
            SUB -> subject = readString(document, path)
            NAME -> name = readString(document, path)
            GIVEN_NAME -> givenName = readString(document, path)
            FAMILY_NAME -> familyName = readString(document, path)
            MIDDLE_NAME -> middleName = readString(document, path)
            NICKNAME -> nickname = readString(document, path)
            PREFERRED_USERNAME -> preferredUsername = readString(document, path)
            PROFILE -> profile = readString(document, path)
            PICTURE -> picture = readString(document, path)
            WEBSITE -> website = readString(document, path)
            EMAIL -> email = readString(document, path)
            EMAIL_VERIFIED -> emailVerified = readBoolean(document, path)
            GENDER -> gender = readString(document, path)
            BIRTHDATE -> birthdate = readDate(document, path)
            ZONEINFO -> zoneinfo = readString(document, path)
            LOCALE -> locale = readString(document, path)
            PHONE_NUMBER -> phoneNumber = readString(document, path)
            PHONE_NUMBER_VERIFIED -> phoneNumberVerified = readBoolean(document, path)
            STREET_ADDRESS -> streetAddress = readString(document, path)
            LOCALITY -> locality = readString(document, path)
            REGION -> region = readString(document, path)
            POSTAL_CODE -> postalCode = readString(document, path)
            COUNTRY -> country = readString(document, path)
            UPDATED_AT -> updatedAt = readUpdatedAt(document, path)
        }
        return this
    }

    /**
     * Read the value at [path] in the provider's answer, `null` where the answer leaves the member out: OpenID
     * Connect Core §5.3.2 has a provider omit a claim it does not return rather than send it as `null`.
     */
    private fun read(document: DocumentContext, path: JsonPath): Any? {
        return try {
            document.read<Any?>(path)
        } catch (_: PathNotFoundException) {
            null
        }
    }

    private fun readString(document: DocumentContext, path: JsonPath): String? {
        return read(document, path)?.toString()
    }

    private fun readBoolean(document: DocumentContext, path: JsonPath): Boolean? {
        return read(document, path) as? Boolean
    }

    private fun readDate(document: DocumentContext, path: JsonPath): LocalDate? {
        return readString(document, path)
            ?.let {
                try {
                    LocalDate.parse(it, DateTimeFormatter.ISO_DATE)
                } catch (e: DateTimeParseException) {
                    null
                }
            }
    }

    /**
     * Read `updated_at` as OpenID Connect Core §5.1 defines it, a JSON number of seconds since the epoch.
     */
    private fun readUpdatedAt(document: DocumentContext, path: JsonPath): LocalDateTime? {
        val epochSeconds = (read(document, path) as? Number)?.toLong() ?: return null
        return try {
            LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.of("UTC"))
        } catch (_: DateTimeException) {
            null
        }
    }

    fun build(provider: EnabledProvider): RawProviderClaims {
        return RawProviderClaims(
            subject = subject ?: throw businessExceptionOf(
                "provider.user_info.missing_subject",
                values = arrayOf("providerId" to provider.id)
            ),
            name = name,
            givenName = givenName,
            familyName = familyName,
            middleName = middleName,
            nickname = nickname,
            preferredUsername = preferredUsername,
            profile = profile,
            picture = picture,
            website = website,
            email = email,
            emailVerified = emailVerified,
            gender = gender,
            birthdate = birthdate,
            zoneinfo = zoneinfo,
            locale = locale,
            phoneNumber = phoneNumber,
            phoneNumberVerified = phoneNumberVerified,
            streetAddress = streetAddress,
            locality = locality,
            region = region,
            postalCode = postalCode,
            country = country,
            updatedAt = updatedAt
        )
    }
}
