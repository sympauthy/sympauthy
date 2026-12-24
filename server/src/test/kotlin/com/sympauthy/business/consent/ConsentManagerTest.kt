package com.sympauthy.business.consent

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.data.consent.ConsentEntity
import com.sympauthy.data.consent.ConsentRepository
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ConsentManagerTest {

    @MockK
    lateinit var consentRepository: ConsentRepository

    @MockK
    lateinit var grantManager: GrantManager

    var consentMapper = ConsentMapper()

    @MockK
    lateinit var userManager: UserManager

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /** The real manager over the stripe table, so a test can say which row was taken before what. */
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var consentManager: ConsentManager

    private val userId = UUID.randomUUID()
    private val audienceId = "test-audience"
    private val clientId = "test-client"
    private val user = User(
        id = userId,
        status = UserStatus.ENABLED,
        creationDate = LocalDateTime.now(),
        sessionId = null
    )
    private val audience = Audience(
        id = audienceId,
        tokenAudience = audienceId,
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )
    private val thirdPartyClientId = "partner-client"
    private val firstPartyClient = client(clientId, ClientKind.FIRST_PARTY)
    private val otherFirstPartyClient = client("other-client", ClientKind.FIRST_PARTY)
    private val thirdPartyClient = client(thirdPartyClientId, ClientKind.THIRD_PARTY)
    private val scopes = listOf("read", "write")
    private val consentId = UUID.randomUUID()
    private val adminId = UUID.randomUUID()

    @Test
    fun `saveConsent - Create the audience consent of a first-party client when none exists`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
        } returns null
        val saved = slot<ConsentEntity>()
        coEvery { consentRepository.save(capture(saved)) } answers { firstArg<ConsentEntity>().withId(consentId) }

        val result = consentManager.saveConsent(user, firstPartyClient, scopes, listOf("read"))

        assertEquals(consentId, result.id)
        assertNull(saved.captured.clientId)
        assertEquals(clientId, saved.captured.promptedByClientId)
        assertEquals(scopes, saved.captured.scopes.toList())
        assertEquals(listOf("read"), saved.captured.userConsentedScopes.toList())
        assertEquals(saved.captured.consentedAt, saved.captured.updatedAt)
        coVerify { userManager.checkPromoted(user.id) }
        coVerify { auditManager.recordPrivilegesAssigned(userId, scopes) }
    }

    @Test
    fun `saveConsent - Create the consent of a third-party client of its own, holding no scope where it asked none`() =
        runTest {
            coJustRun { userManager.checkPromoted(user.id) }
            coEvery {
                consentRepository.findByUserIdAndAudienceIdAndClientIdAndRevokedAtIsNull(
                    userId, audienceId, thirdPartyClientId
                )
            } returns null
            val saved = slot<ConsentEntity>()
            coEvery { consentRepository.save(capture(saved)) } answers { firstArg<ConsentEntity>().withId(consentId) }

            val result = consentManager.saveConsent(user, thirdPartyClient, emptyList(), emptyList())

            assertEquals(thirdPartyClientId, result.clientId)
            assertEquals(thirdPartyClientId, saved.captured.clientId)
            assertEquals(emptyList<String>(), saved.captured.scopes.toList())
            coVerify(exactly = 0) {
                consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(any(), any())
            }
        }

    @Test
    fun `saveConsent - Update the active consent in place, merging the scopes and the ones the person gave`() =
        runTest {
            coJustRun { userManager.checkPromoted(user.id) }
            val consentedAt = LocalDateTime.now().minusDays(1)
            coEvery {
                consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
            } returns entity(scopes = arrayOf("read"), userConsentedScopes = arrayOf("read"), consentedAt = consentedAt)
            coEvery {
                consentRepository.updateScopes(
                    consentId, arrayOf("read", "write"), arrayOf("read", "write"), clientId, any()
                )
            } returns 1

            val result = consentManager.saveConsent(user, firstPartyClient, scopes, listOf("write"))

            assertEquals(consentId, result.id)
            assertEquals(consentedAt, result.consentedAt)
            assertEquals(listOf("read", "write"), result.scopes)
            assertEquals(listOf("read", "write"), result.userConsentedScopes)
            coVerify(exactly = 0) { consentRepository.save(any<ConsentEntity>()) }
            coVerify(exactly = 0) { consentRepository.updateRevokedAt(any(), any(), any(), any()) }
        }

    @Test
    fun `saveConsent - Write nothing where the consent already holds every scope as the person gave it`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        val existing = entity(scopes = arrayOf("read", "write"), userConsentedScopes = arrayOf("write"))
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
        } returns existing

        val result = consentManager.saveConsent(user, otherFirstPartyClient, scopes, listOf("write"))

        assertEquals(existing.updatedAt, result.updatedAt)
        assertEquals(clientId, result.promptedByClientId)
        coVerify(exactly = 0) { consentRepository.updateScopes(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { consentRepository.save(any<ConsentEntity>()) }
        coVerify(exactly = 0) { auditManager.recordPrivilegesAssigned(any(), any()) }
    }

    @Test
    fun `saveConsent - Record as assigned the scopes it lacked and the automatic ones the person gave`() =
        runTest {
            coJustRun { userManager.checkPromoted(user.id) }
            coEvery {
                consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
            } returns entity(scopes = arrayOf("read"), userConsentedScopes = emptyArray())
            coEvery { consentRepository.updateScopes(consentId, any(), any(), any(), any()) } returns 1

            consentManager.saveConsent(user, firstPartyClient, scopes, listOf("read"))

            coVerify { auditManager.recordPrivilegesAssigned(userId, listOf("write", "read")) }
        }

    @Test
    fun `saveConsent - Take no scope from a consent revoked since it was read`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        val saved = slot<ConsentEntity>()
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
        } returns entity(scopes = arrayOf("existing-scope"))
        coEvery { consentRepository.updateScopes(consentId, any(), any(), any(), any()) } returns 0
        coEvery { consentRepository.save(capture(saved)) } answers {
            firstArg<ConsentEntity>().withId(UUID.randomUUID())
        }

        consentManager.saveConsent(user, firstPartyClient, scopes, emptyList())

        assertEquals(scopes, saved.captured.scopes.toList())
    }

    @Test
    fun `saveConsent - Read the active consent under the lock revokeConsent takes`() = runTest {
        coJustRun { userManager.checkPromoted(user.id) }
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
        } returns null
        coEvery { consentRepository.save(any<ConsentEntity>()) } answers { firstArg<ConsentEntity>().withId(consentId) }

        consentManager.saveConsent(user, firstPartyClient, scopes, emptyList())

        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
            consentRepository.save(any<ConsentEntity>())
        }
    }

    @Test
    fun `findActiveConsentOrNull - Find the audience consent for a first-party client`() = runTest {
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdIsNullAndRevokedAtIsNull(userId, audienceId)
        } returns entity()

        assertEquals(consentId, consentManager.findActiveConsentOrNull(userId, firstPartyClient)?.id)
    }

    @Test
    fun `findActiveConsentOrNull - Find the consent of its own for a third-party client`() = runTest {
        coEvery {
            consentRepository.findByUserIdAndAudienceIdAndClientIdAndRevokedAtIsNull(
                userId, audienceId, thirdPartyClientId
            )
        } returns null

        assertNull(consentManager.findActiveConsentOrNull(userId, thirdPartyClient))
    }

    @Test
    fun `findActiveConsentsByUser - Return mapped consents`() = runTest {
        val secondId = UUID.randomUUID()
        coEvery { consentRepository.findByUserIdAndRevokedAtIsNull(userId) } returns
            listOf(entity(), entity().withId(secondId))

        val result = consentManager.findActiveConsentsByUser(userId)

        assertEquals(listOf(consentId, secondId), result.map(Consent::id))
    }

    @Test
    fun `listActiveConsentsByClient - Page the audience consents for a first-party client`() = runTest {
        coEvery { consentRepository.findActiveByAudienceIdAndClientIdIsNull(audienceId, 20, 40) } returns
            listOf(entity())
        coEvery {
            consentRepository.findActiveByAudienceIdAndClientIdIsNullAndProvider(audienceId, "google", null, 20, 0)
        } returns emptyList()

        assertEquals(
            listOf(consentId),
            consentManager.listActiveConsentsByClient(firstPartyClient, null, null, 2, 20).map(Consent::id)
        )
        assertEquals(
            emptyList<Consent>(),
            consentManager.listActiveConsentsByClient(firstPartyClient, "google", null, 0, 20)
        )
    }

    @Test
    fun `listActiveConsentsByClient - Page the consents of its own for a third-party client`() = runTest {
        coEvery {
            consentRepository.findActiveByAudienceIdAndClientId(audienceId, thirdPartyClientId, 20, 0)
        } returns listOf(entity())
        coEvery {
            consentRepository.findActiveByAudienceIdAndClientIdAndProvider(
                audienceId, thirdPartyClientId, "google", "subject", 20, 0
            )
        } returns emptyList()

        assertEquals(1, consentManager.listActiveConsentsByClient(thirdPartyClient, null, null, 0, 20).size)
        assertEquals(
            emptyList<Consent>(),
            consentManager.listActiveConsentsByClient(thirdPartyClient, "google", "subject", 0, 20)
        )
    }

    @Test
    fun `countActiveConsentsByClient - Count the consents the client acts under`() = runTest {
        coEvery { consentRepository.countActiveByAudienceIdAndClientIdIsNull(audienceId) } returns 3
        coEvery {
            consentRepository.countActiveByAudienceIdAndClientIdIsNullAndProvider(audienceId, "google", null)
        } returns 2
        coEvery { consentRepository.countActiveByAudienceIdAndClientId(audienceId, thirdPartyClientId) } returns 1
        coEvery {
            consentRepository.countActiveByAudienceIdAndClientIdAndProvider(
                audienceId, thirdPartyClientId, "google", null
            )
        } returns 0

        assertEquals(3, consentManager.countActiveConsentsByClient(firstPartyClient, null, null))
        assertEquals(2, consentManager.countActiveConsentsByClient(firstPartyClient, "google", null))
        assertEquals(1, consentManager.countActiveConsentsByClient(thirdPartyClient, null, null))
        assertEquals(0, consentManager.countActiveConsentsByClient(thirdPartyClient, "google", null))
    }

    @Test
    fun `revokeConsent - Revoke the grants opened under the consent at the moment it revokes it`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns entity()
        val consentRevokedAt = slot<LocalDateTime>()
        val grantsRevokedAt = slot<LocalDateTime>()
        coEvery {
            consentRepository.updateRevokedAt(consentId, capture(consentRevokedAt), "ADMIN", adminId)
        } returns 1
        coEvery {
            grantManager.revokeGrantsByConsent(
                userId, consentId, capture(grantsRevokedAt), GrantRevokedBy.CONSENT_REVOKED, adminId,
                AuditCause.Administrator(adminId)
            )
        } returns 2

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, adminId)

        assertEquals(consentRevokedAt.captured, grantsRevokedAt.captured)
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            consentRepository.updateRevokedAt(consentId, any(), "ADMIN", adminId)
            grantManager.revokeGrantsByConsent(
                userId, consentId, any(), GrantRevokedBy.CONSENT_REVOKED, adminId, AuditCause.Administrator(adminId)
            )
        }
    }

    @Test
    fun `revokeConsent - Record the scopes it revoked as removed by whoever revoked them`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns entity()
        coEvery { consentRepository.updateRevokedAt(consentId, any(), "ADMIN", adminId) } returns 1
        coEvery { grantManager.revokeGrantsByConsent(any(), any(), any(), any(), any(), any()) } returns 0
        coEvery { consentRepository.updateRevokedAt(consentId, any(), "USER", userId) } returns 1

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, adminId)
        consentManager.revokeConsent(consent(), ConsentRevokedBy.USER, userId)

        coVerifyOrder {
            consentRepository.updateRevokedAt(consentId, any(), "ADMIN", adminId)
            auditManager.recordPrivilegesRemoved(userId, scopes, AuditCause.Administrator(adminId))
            consentRepository.updateRevokedAt(consentId, any(), "USER", userId)
            auditManager.recordPrivilegesRemoved(userId, scopes, AuditCause.Person(userId))
        }
    }

    @Test
    fun `revokeConsent - Name an administrator revoking a consent of their own as one, on the grants too`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns entity()
        coEvery { consentRepository.updateRevokedAt(consentId, any(), "ADMIN", userId) } returns 1
        coEvery { grantManager.revokeGrantsByConsent(any(), any(), any(), any(), any(), any()) } returns 1

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, userId)

        coVerify { auditManager.recordPrivilegesRemoved(userId, scopes, AuditCause.Administrator(userId)) }
        coVerify {
            grantManager.revokeGrantsByConsent(
                userId, consentId, any(), GrantRevokedBy.CONSENT_REVOKED, userId, AuditCause.Administrator(userId)
            )
        }
    }

    @Test
    fun `revokeConsent - Revoke no grant where updating the consent reaches no row`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns entity()
        coEvery { consentRepository.updateRevokedAt(consentId, any(), "ADMIN", adminId) } returns 0

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, adminId)

        coVerify(exactly = 0) {
            grantManager.revokeGrantsByConsent(any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { auditManager.recordPrivilegesRemoved(any(), any(), any()) }
    }

    @Test
    fun `revokeConsent - Record the scopes the consent holds under the lock, not those it was read with`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns
            entity(scopes = arrayOf("read", "write", "delete"))
        coEvery { consentRepository.updateRevokedAt(consentId, any(), "ADMIN", adminId) } returns 1
        coEvery { grantManager.revokeGrantsByConsent(any(), any(), any(), any(), any(), any()) } returns 0

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, adminId)

        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            consentRepository.findByIdAndRevokedAtIsNull(consentId)
            auditManager.recordPrivilegesRemoved(
                userId, listOf("read", "write", "delete"), AuditCause.Administrator(adminId)
            )
        }
    }

    @Test
    fun `revokeConsent - Write nothing where the consent was revoked since it was read`() = runTest {
        coEvery { consentRepository.findByIdAndRevokedAtIsNull(consentId) } returns null

        consentManager.revokeConsent(consent(), ConsentRevokedBy.ADMIN, adminId)

        coVerify(exactly = 0) { consentRepository.updateRevokedAt(any(), any(), any(), any()) }
        coVerify(exactly = 0) { grantManager.revokeGrantsByConsent(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { auditManager.recordPrivilegesRemoved(any(), any(), any()) }
    }

    private fun client(id: String, kind: ClientKind) = Client(
        id = id,
        secret = null,
        audience = audience,
        kind = kind,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null
    )

    private fun consent() = Consent(
        id = consentId,
        userId = userId,
        audienceId = audienceId,
        clientId = null,
        promptedByClientId = clientId,
        scopes = scopes,
        userConsentedScopes = emptyList(),
        consentedAt = LocalDateTime.now(),
        updatedAt = LocalDateTime.now(),
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    private fun entity(
        scopes: Array<String> = this.scopes.toTypedArray(),
        userConsentedScopes: Array<String> = emptyArray(),
        consentedAt: LocalDateTime = LocalDateTime.now().minusDays(1)
    ) = ConsentEntity(
        userId = userId,
        audienceId = audienceId,
        clientId = null,
        promptedByClientId = clientId,
        scopes = scopes,
        userConsentedScopes = userConsentedScopes,
        consentedAt = consentedAt,
        updatedAt = consentedAt
    ).apply { id = consentId }

    private fun ConsentEntity.withId(id: UUID) = apply { this.id = id }
}
