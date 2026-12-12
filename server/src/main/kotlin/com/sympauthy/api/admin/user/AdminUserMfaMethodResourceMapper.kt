package com.sympauthy.api.admin.user

import com.sympauthy.business.collection.MfaEnrollmentCollectionManager.EnrolledMfaMethod
import com.sympauthy.platform.wireName
import jakarta.inject.Singleton

@Singleton
class AdminUserMfaMethodResourceMapper {

    fun toResource(method: EnrolledMfaMethod): AdminUserMfaMethodResource {
        return AdminUserMfaMethodResource(
            mfaId = method.id,
            type = method.type.wireName,
            registeredAt = method.confirmedDate
        )
    }
}
