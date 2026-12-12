package com.sympauthy.api.admin.user

import com.sympauthy.business.collection.MfaEnrollmentCollectionManager.EnrolledMfaMethod
import com.sympauthy.business.mfa.MfaMethodType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class AdminUserMfaMethodResourceMapperTest {

    private val mapper = AdminUserMfaMethodResourceMapper()

    @Test
    fun `toResource - Publishes an MFA method under the type it is, registered when it was confirmed`() {
        MfaMethodType.entries.forEach { type ->
            val method = EnrolledMfaMethod(
                id = UUID.randomUUID(),
                type = type,
                creationDate = LocalDateTime.of(2026, 1, 1, 10, 0),
                confirmedDate = LocalDateTime.of(2026, 1, 1, 10, 1)
            )

            val resource = mapper.toResource(method)

            assertEquals(method.id, resource.mfaId)
            assertEquals(type.name.lowercase(), resource.type)
            assertEquals(method.confirmedDate, resource.registeredAt)
        }
    }
}
