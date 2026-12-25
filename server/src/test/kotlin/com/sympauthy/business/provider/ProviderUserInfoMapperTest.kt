package com.sympauthy.business.provider

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.data.provider.ProviderUserInfoEntity
import com.sympauthy.data.provider.ProviderUserInfoEntityId
import io.micronaut.http.HttpStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

class ProviderUserInfoMapperTest {

    private val mapper = ProviderUserInfoMapper()

    private fun entity(subject: String) = ProviderUserInfoEntity(
        id = ProviderUserInfoEntityId(providerId = "test-provider", userId = UUID.randomUUID()),
        linkDate = LocalDateTime.now(),
        fetchDate = LocalDateTime.now(),
        changeDate = LocalDateTime.now(),
        subject = subject,
        sessionId = null,
    )

    @Test
    fun `toRawProviderUserInfo - Read the subject the row stores`() {
        assertEquals("42", mapper.toRawProviderUserInfo(entity(subject = "42")).subject)
    }

    @Test
    fun `toRawProviderUserInfo - Refuse a row whose subject holds nothing visible`() {
        val failure = assertThrows<BusinessException> {
            mapper.toRawProviderUserInfo(entity(subject = ""))
        }

        assertEquals("mapper.provider_user_info.invalid_property", failure.detailsId)
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.recommendedStatus)
        assertEquals("subject", failure.values["property"])
    }
}
