package com.sympauthy.business.provider

import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.data.provider.ProviderUserInfoEntity
import com.sympauthy.data.provider.ProviderUserInfoEntityId
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

@Singleton
class ProviderUserInfoMapper {

    fun toProviderUserInfo(entity: ProviderUserInfoEntity): ProviderUserInfo {
        return ProviderUserInfo(
            providerId = entity.id.providerId,
            userId = entity.id.userId,
            linkDate = entity.linkDate,
            fetchDate = entity.fetchDate,
            changeDate = entity.changeDate,
            sessionId = entity.sessionId,
            userInfo = toRawProviderUserInfo(entity),
        )
    }

    /**
     * Read the claims a provider link stores into [RawProviderClaims].
     *
     * Throws `mapper.provider_user_info.invalid_property` where the row's subject is not one [isProviderSubject]
     * accepts.
     */
    fun toRawProviderUserInfo(entity: ProviderUserInfoEntity): RawProviderClaims {
        if (!isProviderSubject(entity.subject)) {
            throw internalBusinessExceptionOf("mapper.provider_user_info.invalid_property", "property" to "subject")
        }
        return RawProviderClaims(
            subject = entity.subject,
            name = entity.name,
            givenName = entity.givenName,
            familyName = entity.familyName,
            middleName = entity.middleName,
            nickname = entity.nickname,
            preferredUsername = entity.preferredUsername,
            profile = entity.profile,
            picture = entity.picture,
            website = entity.website,
            email = entity.email,
            emailVerified = entity.emailVerified,
            gender = entity.gender,
            birthdate = entity.birthdate,
            zoneinfo = entity.zoneinfo,
            locale = entity.locale,
            phoneNumber = entity.phoneNumber,
            phoneNumberVerified = entity.phoneNumberVerified,
            streetAddress = entity.streetAddress,
            locality = entity.locality,
            region = entity.region,
            postalCode = entity.postalCode,
            country = entity.country,
            updatedAt = entity.updatedAt,
        )
    }

    fun toEntity(
        providerId: String,
        userId: UUID,
        sessionId: UUID?,
        userInfo: RawProviderClaims,
        linkDate: LocalDateTime,
        fetchDate: LocalDateTime,
        changeDate: LocalDateTime
    ): ProviderUserInfoEntity {
        return ProviderUserInfoEntity(
            id = toEntityId(providerId, userId),
            linkDate = linkDate,
            fetchDate = fetchDate,
            changeDate = changeDate,
            subject = userInfo.subject,
            sessionId = sessionId,
            name = userInfo.name,
            givenName = userInfo.givenName,
            familyName = userInfo.familyName,
            middleName = userInfo.middleName,
            nickname = userInfo.nickname,
            preferredUsername = userInfo.preferredUsername,
            profile = userInfo.profile,
            picture = userInfo.picture,
            website = userInfo.website,
            email = userInfo.email,
            emailVerified = userInfo.emailVerified,
            gender = userInfo.gender,
            birthdate = userInfo.birthdate,
            zoneinfo = userInfo.zoneinfo,
            locale = userInfo.locale,
            phoneNumber = userInfo.phoneNumber,
            phoneNumberVerified = userInfo.phoneNumberVerified,
            streetAddress = userInfo.streetAddress,
            locality = userInfo.locality,
            region = userInfo.region,
            postalCode = userInfo.postalCode,
            country = userInfo.country,
            updatedAt = userInfo.updatedAt,
        )
    }

    fun toEntityId(
        providerId: String,
        userId: UUID
    ): ProviderUserInfoEntityId {
        return ProviderUserInfoEntityId(
            providerId = providerId,
            userId = userId,
        )
    }
}
