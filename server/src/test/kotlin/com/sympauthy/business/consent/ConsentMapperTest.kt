package com.sympauthy.business.consent

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.data.consent.ConsentEntity
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

class ConsentMapperTest {

    private val mapper = ConsentMapper()

    @Test
    fun `toConsent - map all fields`() {
        val id = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val revokedById = UUID.randomUUID()
        val consentedAt = LocalDateTime.now().minusHours(1)
        val updatedAt = LocalDateTime.now().minusMinutes(30)
        val revokedAt = LocalDateTime.now().minusMinutes(1)
        val entity = entity(
            id = id,
            userId = userId,
            clientId = "partner",
            scopes = arrayOf("openid", "profile"),
            userConsentedScopes = arrayOf("profile"),
            consentedAt = consentedAt,
            updatedAt = updatedAt,
            revokedAt = revokedAt,
            revokedBy = ConsentRevokedBy.ADMIN.name,
            revokedById = revokedById,
        )

        val consent = mapper.toConsent(entity)

        assertEquals(id, consent.id)
        assertEquals(userId, consent.userId)
        assertEquals("audience", consent.audienceId)
        assertEquals("partner", consent.clientId)
        assertEquals("client", consent.promptedByClientId)
        assertEquals(listOf("openid", "profile"), consent.scopes)
        assertEquals(listOf("profile"), consent.userConsentedScopes)
        assertEquals(consentedAt, consent.consentedAt)
        assertEquals(updatedAt, consent.updatedAt)
        assertEquals(revokedAt, consent.revokedAt)
        assertEquals(ConsentRevokedBy.ADMIN, consent.revokedBy)
        assertEquals(revokedById, consent.revokedById)
    }

    @Test
    fun `toConsent - map an active consent with no revocation`() {
        val consent = mapper.toConsent(entity())

        assertNull(consent.revokedAt)
        assertNull(consent.revokedBy)
        assertNull(consent.revokedById)
    }

    @Test
    fun `toConsent - throw when revokedBy is unknown`() {
        val entity = entity(
            revokedAt = LocalDateTime.now().minusMinutes(1),
            revokedBy = "UNKNOWN",
        )

        val exception = assertThrows<BusinessException> {
            mapper.toConsent(entity)
        }
        assertEquals("mapper.consent.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    private fun entity(
        id: UUID? = UUID.randomUUID(),
        userId: UUID = UUID.randomUUID(),
        clientId: String? = null,
        scopes: Array<String> = arrayOf("openid"),
        userConsentedScopes: Array<String> = emptyArray(),
        consentedAt: LocalDateTime = LocalDateTime.now().minusHours(1),
        updatedAt: LocalDateTime = consentedAt,
        revokedAt: LocalDateTime? = null,
        revokedBy: String? = null,
        revokedById: UUID? = null,
    ): ConsentEntity {
        return ConsentEntity(
            userId = userId,
            audienceId = "audience",
            clientId = clientId,
            promptedByClientId = "client",
            scopes = scopes,
            userConsentedScopes = userConsentedScopes,
            consentedAt = consentedAt,
            updatedAt = updatedAt,
            revokedAt = revokedAt,
            revokedBy = revokedBy,
            revokedById = revokedById,
        ).apply { this.id = id }
    }
}
