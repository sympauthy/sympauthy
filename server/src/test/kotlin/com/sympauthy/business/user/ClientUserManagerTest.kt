package com.sympauthy.business.user

import com.sympauthy.api.criteriaOf
import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.collection.CollectionCriteria
import com.sympauthy.business.collection.PageParams
import com.sympauthy.business.consent.Consent
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.provider.RawProviderClaims
import io.mockk.coEvery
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
class ClientUserManagerTest {

    @MockK
    lateinit var consentManager: ConsentManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @InjectMockKs
    lateinit var manager: ClientUserManager

    private val audienceId = "test-audience"
    private val audience = Audience(
        id = audienceId,
        tokenAudience = audienceId,
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )
    private val client = Client(
        id = "test-client",
        secret = null,
        audience = audience,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null,
        kind = ClientKind.FIRST_PARTY
    )

    private fun mockUser(id: UUID = UUID.randomUUID()) = User(
        id = id,
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )

    private fun mockConsent(userId: UUID, promptedByClientId: String = "test-client") = Consent(
        id = UUID.randomUUID(),
        userId = userId,
        audienceId = "test-audience",
        clientId = null,
        promptedByClientId = promptedByClientId,
        scopes = listOf("profile", "email"),
        userConsentedScopes = emptyList(),
        consentedAt = LocalDateTime.now(),
        updatedAt = LocalDateTime.now(),
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    private fun mockCollectedClaim(userId: UUID) = CollectedClaim(
        userId = userId,
        claim = mockk<EnabledClaim>(),
        value = "user@test.com",
        verified = true,
        collectionDate = LocalDateTime.now(),
        verificationDate = LocalDateTime.now()
    )

    private fun mockProviderUserInfo(userId: UUID, providerId: String, subject: String) = ProviderUserInfo(
        providerId = providerId,
        userId = userId,
        linkDate = LocalDateTime.now(),
        fetchDate = LocalDateTime.now(),
        changeDate = LocalDateTime.now(),
        sessionId = null,
        userInfo = RawProviderClaims(subject = subject)
    )

    @Test
    fun `listUsersForClient - Return empty when no consents`() = runTest {
        coEvery { consentManager.listActiveConsentsByClient(client, null, null, 0, 20) } returns emptyList()
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 0

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(0, 20))

        assertTrue(page.items.isEmpty())
        assertEquals(0, page.total)
    }

    @Test
    fun `listUsersForClient - Report the total even on a page past the last`() = runTest {
        coEvery { consentManager.listActiveConsentsByClient(client, null, null, 5, 20) } returns emptyList()
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 42

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(5, 20))

        assertTrue(page.items.isEmpty())
        assertEquals(42, page.total)
    }

    @Test
    fun `listUsersForClient - Return users with active consents`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockUser(userId)
        val consent = mockConsent(userId)

        coEvery { consentManager.listActiveConsentsByClient(client, null, null, 0, 20) } returns listOf(consent)
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 1
        coEvery { userManager.listByIds(listOf(userId)) } returns listOf(user)
        coEvery { collectedClaimManager.listIdentifierByUserIds(listOf(userId)) } returns emptyList()
        coEvery { providerClaimsManager.listByUserIds(listOf(userId)) } returns emptyList()

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(0, 20))

        assertEquals(1, page.items.size)
        assertEquals(userId, page.items[0].user.id)
        assertSame(consent, page.items[0].consent)
        assertEquals(1, page.total)
    }

    @Test
    fun `listUsersForClient - Attach each user their own claims and providers`() = runTest {
        val userId1 = UUID.randomUUID()
        val userId2 = UUID.randomUUID()
        val consent1 = mockConsent(userId1)
        val consent2 = mockConsent(userId2)
        val claim1 = mockCollectedClaim(userId1)
        val provider2 = mockProviderUserInfo(userId2, "discord", "456")

        coEvery {
            consentManager.listActiveConsentsByClient(client, null, null, 0, 20)
        } returns listOf(consent1, consent2)
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 2
        coEvery { userManager.listByIds(listOf(userId1, userId2)) } returns listOf(
            mockUser(userId1),
            mockUser(userId2)
        )
        coEvery {
            collectedClaimManager.listIdentifierByUserIds(listOf(userId1, userId2))
        } returns listOf(claim1)
        coEvery { providerClaimsManager.listByUserIds(listOf(userId1, userId2)) } returns listOf(provider2)

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(0, 20))

        assertEquals(listOf(claim1), page.items[0].identifierClaims)
        assertTrue(page.items[0].providers.isEmpty())
        assertTrue(page.items[1].identifierClaims.isEmpty())
        assertEquals(listOf(provider2), page.items[1].providers)
    }

    /**
     * The batch read is deliberately answered in the reverse of the consent order: the page must follow the
     * order the consent query guarantees, not the one an IN-list happens to come back in.
     */
    @Test
    fun `listUsersForClient - Follow the consent order rather than the user batch order`() = runTest {
        val userIds = (1..3).map { UUID.randomUUID() }
        val consents = userIds.map { mockConsent(it) }

        coEvery { consentManager.listActiveConsentsByClient(client, null, null, 0, 20) } returns consents
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 3
        coEvery { userManager.listByIds(userIds) } returns userIds.map(::mockUser).reversed()
        coEvery { collectedClaimManager.listIdentifierByUserIds(userIds) } returns emptyList()
        coEvery { providerClaimsManager.listByUserIds(userIds) } returns emptyList()

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(0, 20))

        assertEquals(userIds, page.items.map { it.user.id })
    }

    @Test
    fun `listUsersForClient - Drop a consent whose user has disappeared`() = runTest {
        val userId1 = UUID.randomUUID()
        val userId2 = UUID.randomUUID()
        val consents = listOf(mockConsent(userId1), mockConsent(userId2))

        coEvery { consentManager.listActiveConsentsByClient(client, null, null, 0, 20) } returns consents
        coEvery { consentManager.countActiveConsentsByClient(client, null, null) } returns 2
        coEvery { userManager.listByIds(listOf(userId1, userId2)) } returns listOf(mockUser(userId2))
        coEvery { collectedClaimManager.listIdentifierByUserIds(listOf(userId1, userId2)) } returns emptyList()
        coEvery { providerClaimsManager.listByUserIds(listOf(userId1, userId2)) } returns emptyList()

        val page = manager.listUsersForClient(client, CollectionCriteria.NONE, PageParams(0, 20))

        assertEquals(listOf(userId2), page.items.map { it.user.id })
    }

    @Test
    fun `listUsersForClient - Pass the provider filter and the page down to the consent query`() = runTest {
        val userId = UUID.randomUUID()
        val consent = mockConsent(userId)
        val provider = mockProviderUserInfo(userId, "discord", "123")

        coEvery {
            consentManager.listActiveConsentsByClient(client, "discord", "123", 1, 2)
        } returns listOf(consent)
        coEvery { consentManager.countActiveConsentsByClient(client, "discord", "123") } returns 3
        coEvery { userManager.listByIds(listOf(userId)) } returns listOf(mockUser(userId))
        coEvery { collectedClaimManager.listIdentifierByUserIds(listOf(userId)) } returns emptyList()
        coEvery { providerClaimsManager.listByUserIds(listOf(userId)) } returns listOf(provider)

        val page = manager.listUsersForClient(
            client, criteriaOf("provider_id" to "discord", "subject" to "123"), PageParams(1, 2)
        )

        assertEquals(listOf(userId), page.items.map { it.user.id })
        assertEquals(3, page.total)
    }

    @Test
    fun `findUserForClientOrNull - Return user with active consent`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockUser(userId)
        val consent = mockConsent(userId)

        coEvery { consentManager.findActiveConsentOrNull(userId, client) } returns consent
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { collectedClaimManager.findIdentifierByUserId(userId) } returns emptyList()
        coEvery { providerClaimsManager.findByUserId(userId) } returns emptyList()

        val result = manager.findUserForClientOrNull(client, userId)

        assertNotNull(result)
        assertEquals(userId, result!!.user.id)
        assertSame(consent, result.consent)
    }

    @Test
    fun `findUserForClientOrNull - Return null when no consent`() = runTest {
        val userId = UUID.randomUUID()

        coEvery { consentManager.findActiveConsentOrNull(userId, client) } returns null

        val result = manager.findUserForClientOrNull(client, userId)

        assertNull(result)
    }

    @Test
    fun `findUserForClientOrNull - Return null when user not found`() = runTest {
        val userId = UUID.randomUUID()
        val consent = mockConsent(userId)

        coEvery { consentManager.findActiveConsentOrNull(userId, client) } returns consent
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val result = manager.findUserForClientOrNull(client, userId)

        assertNull(result)
    }

    @Test
    fun `listUsersForClient - Refuse a subject sent without the provider it belongs to`() = runTest {
        // Nothing is stubbed on purpose: reaching the assertion is proof no query was run for a
        // subject that identifies nobody on its own.
        val exception = assertThrows<BusinessException> {
            manager.listUsersForClient(client, criteriaOf("subject" to "123"), PageParams(0, 20))
        }

        assertEquals("client.subject_without_provider", exception.detailsId)
    }

    @Test
    fun `listUsersForClient - Answer nothing where one field carries two values`() = runTest {
        // Nothing is stubbed on purpose: no row holds both providers, and the query takes one value
        // per field, so the answer is given without asking the database for it.
        val criteria = criteriaOf("provider_id" to "google", "provider_id" to "github")

        val page = manager.listUsersForClient(client, criteria, PageParams(0, 20))

        assertTrue(page.items.isEmpty())
        assertEquals(0, page.total)
    }

    private suspend fun criteriaOf(vararg filters: Pair<String, String>) =
        manager.capabilities().criteriaOf(*filters)
}
