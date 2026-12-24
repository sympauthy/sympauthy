package com.sympauthy.api.admin.user

import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.admin.client.AdminClientReferenceResource
import com.sympauthy.api.collectionRequest
import com.sympauthy.api.defaultPaginationUtil
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.noCapabilities
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.collection.ConsentCollectionManager
import com.sympauthy.business.collection.ConsentCollectionManager.ConsentWithClient
import com.sympauthy.business.collection.Page
import com.sympauthy.business.collection.PageParams
import com.sympauthy.business.consent.Consent
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.consent.ConsentRevokedBy
import com.sympauthy.business.token.AuthenticationToken
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.security.UserAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class AdminConsentControllerTest {

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var consentManager: ConsentManager

    @MockK
    lateinit var consentCollectionManager: ConsentCollectionManager

    @MockK
    lateinit var consentMapper: AdminConsentResourceMapper

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @InjectMockKs
    lateinit var controller: AdminConsentController

    private val userId: UUID = UUID.randomUUID()
    private val consentedAt: LocalDateTime = LocalDateTime.of(2025, 1, 1, 0, 0)

    private fun id(last: Int): UUID = UUID.fromString("00000000-0000-0000-0000-00000000000$last")

    private fun consent(id: UUID, consentedAt: LocalDateTime) = Consent(
        id = id,
        userId = userId,
        audienceId = "default",
        clientId = null,
        promptedByClientId = "client",
        scopes = listOf("openid"),
        userConsentedScopes = emptyList(),
        consentedAt = consentedAt,
        updatedAt = consentedAt,
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    private fun mockResource(consentId: UUID) = AdminConsentResource(
        consentId = consentId,
        userId = userId,
        audienceId = "default",
        promptedByClient = AdminClientReferenceResource(id = "client", displayName = null),
        scopes = listOf("openid"),
        userConsentedScopes = emptyList(),
        consentedAt = consentedAt,
        updatedAt = consentedAt,
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    @Test
    fun `listConsents - Map every consent the page holds, and publish the page it came in`() = runTest {
        val consent = ConsentWithClient(consent(id(1), consentedAt), null, ClientReference("client", null))
        val resource = mockResource(consent.consent.id)

        val user = mockk<User>()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { consentCollectionManager.capabilities() } returns noCapabilities()
        coEvery { consentCollectionManager.listUserConsents(user, any(), PageParams(0, 20)) } returns Page(
            items = listOf(consent),
            page = 3,
            size = 7,
            total = 42
        )
        every { consentMapper.toResource(consent) } returns resource

        val result = controller.listConsents(collectionRequest(), userId, null, null, null, null)

        assertSame(resource, result.consents.single())
        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }

    @Test
    fun `revokeConsent - Revoke the consent the identifier names, as the administrator`() = runTest {
        val adminId = UUID.randomUUID()
        val consent = consent(id(2), consentedAt)
        coEvery { consentManager.findActiveConsentOfUserOrNull(userId, consent.id) } returns consent
        coJustRun { consentManager.revokeConsent(consent, ConsentRevokedBy.ADMIN, adminId) }

        controller.revokeConsent(userId, consent.id, authenticationOf(adminId))

        coVerify { consentManager.revokeConsent(consent, ConsentRevokedBy.ADMIN, adminId) }
    }

    @Test
    fun `revokeConsent - Answer 404 for a consent the user does not hold active`() = runTest {
        coEvery { consentManager.findActiveConsentOfUserOrNull(userId, id(3)) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.revokeConsent(userId, id(3), authenticationOf(UUID.randomUUID()))
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) { consentManager.revokeConsent(any(), any(), any()) }
    }

    private fun authenticationOf(userId: UUID): UserAuthentication = mockk {
        every { authenticationToken } returns mockk<AuthenticationToken> {
            every { grant } returns mockk { every { this@mockk.userId } returns userId }
        }
    }
}
