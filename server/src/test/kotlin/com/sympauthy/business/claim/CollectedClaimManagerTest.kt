package com.sympauthy.business.claim

import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.audit.AuditUserChanges
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.user.TakenIdentifier
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.LockMetrics
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class CollectedClaimManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var userManager: UserManager

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /**
     * The real manager over the stripe table, so a test can say which row was taken. A double answering for
     * `withLock` would run the block whether or not anything was ever locked, and the key naming the value
     * as `collected_claims` spells it is half of what makes this agree with the promotion.
     */
    var lockManager: LockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop()))

    @MockK
    lateinit var collectedClaimRepository: CollectedClaimRepository

    @MockK
    lateinit var collectedClaimMapper: CollectedClaimMapper

    @MockK
    lateinit var collectedClaimUpdateMapper: CollectedClaimUpdateMapper

    @MockK
    lateinit var claimValueValidator: ClaimValueValidator

    @MockK
    lateinit var claimValueMapper: ClaimValueMapper

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @SpyK
    @InjectMockKs
    lateinit var manager: CollectedClaimManager

    private val collectionDate = LocalDateTime.of(2026, 2, 3, 4, 5)

    @Test
    fun `findByUserId - Return collected claims for user`() = runTest {
        val userId = UUID.randomUUID()
        val entity1 = mockk<CollectedClaimEntity>()
        val entity2 = mockk<CollectedClaimEntity>()
        val collectedClaim1 = mockk<CollectedClaim>()
        val collectedClaim2 = mockk<CollectedClaim>()

        coEvery { collectedClaimRepository.findByUserId(userId) } returns listOf(entity1, entity2)
        every { collectedClaimMapper.toCollectedClaim(entity1) } returns collectedClaim1
        every { collectedClaimMapper.toCollectedClaim(entity2) } returns collectedClaim2

        val result = manager.findByUserId(userId)

        assertEquals(2, result.count())
        assertSame(collectedClaim1, result[0])
        assertSame(collectedClaim2, result[1])
    }

    @Test
    fun `findByUserId - Filter out null values from mapper`() = runTest {
        val userId = UUID.randomUUID()
        val entity1 = mockk<CollectedClaimEntity>()
        val entity2 = mockk<CollectedClaimEntity>()
        val collectedClaim1 = mockk<CollectedClaim>()

        coEvery { collectedClaimRepository.findByUserId(userId) } returns listOf(entity1, entity2)
        every { collectedClaimMapper.toCollectedClaim(entity1) } returns collectedClaim1
        every { collectedClaimMapper.toCollectedClaim(entity2) } returns null

        val result = manager.findByUserId(userId)

        assertEquals(1, result.count())
        assertSame(collectedClaim1, result[0])
    }

    @Test
    fun `listUsersWithIdentifierClaims - Pair each account with the identifier claims it holds`() = runTest {
        val anaId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val ana = mockk<User> { every { id } returns anaId }
        val bob = mockk<User> { every { id } returns bobId }
        val entity = mockk<CollectedClaimEntity>()
        val anasEmail = mockk<CollectedClaim> { every { userId } returns anaId }

        coEvery { userManager.listByIds(listOf(anaId, bobId)) } returns listOf(ana, bob)
        every { claimManager.listIdentifierClaims() } returns listOf(
            mockk<EnabledClaim> { every { id } returns "email" }
        )
        coEvery {
            collectedClaimRepository.findByUserIdInListAndClaimInList(listOf(anaId, bobId), listOf("email"))
        } returns listOf(entity)
        every { collectedClaimMapper.toCollectedClaim(entity) } returns anasEmail

        val result = manager.listUsersWithIdentifierClaims(listOf(anaId, bobId, anaId))

        assertEquals(listOf(anasEmail), result[anaId]?.identifierClaims)
        assertEquals(emptyList<CollectedClaim>(), result[bobId]?.identifierClaims)
    }

    @Test
    fun `listUsersWithIdentifierClaims - Leave out an account still being signed up, reading no claim for it`() =
        runTest {
            val provisionalId = UUID.randomUUID()
            // The account is provisional, so the committed-rows-only read answers with nothing.
            coEvery { userManager.listByIds(listOf(provisionalId)) } returns emptyList()

            assertTrue(manager.listUsersWithIdentifierClaims(listOf(provisionalId)).isEmpty())
            coVerify(exactly = 0) { collectedClaimRepository.findByUserIdInListAndClaimInList(any(), any()) }
        }

    @Test
    fun `writeUpdates - Return the created, the updated and the untouched claims`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
        }
        val updatedClaim = "updated"
        val deletedClaim = "deleted"
        val keptClaim = "kept"

        // Nothing looks at which claim the created entity carries; it is mapped and returned.
        val createdEntity = mockk<CollectedClaimEntity>()
        val updatedEntity = mockk<CollectedClaimEntity> {
            every { claim } returns updatedClaim
        }
        val deletedEntity = mockk<CollectedClaimEntity> {
            every { claim } returns deletedClaim
        }
        val keptEntity = mockk<CollectedClaimEntity> {
            every { claim } returns keptClaim
        }

        val created = mockk<CollectedClaim>()
        val updated = mockk<CollectedClaim>()
        val kept = mockk<CollectedClaim>()

        // The updates are handed straight to the three helpers below, which are stubbed on the spy.
        val updates = List(3) { mockk<CollectedClaimUpdate>() }

        coEvery { collectedClaimRepository.findByUserId(userId) } returns
                listOf(updatedEntity, deletedEntity, keptEntity)
        val createdDate = slot<LocalDateTime>()
        val updatedDate = slot<LocalDateTime>()
        coEvery {
            manager.createMissingClaims(user, any(), updates, capture(createdDate))
        } returns listOf(createdEntity)
        coEvery { manager.updateExistingClaims(any(), updates, capture(updatedDate)) } returns listOf(updatedEntity)
        coEvery { manager.deleteExistingClaimsUpdatedToNull(any(), updates) } returns listOf(deletedEntity)
        every { collectedClaimMapper.toCollectedClaim(createdEntity) } returns created
        every { collectedClaimMapper.toCollectedClaim(updatedEntity) } returns updated
        every { collectedClaimMapper.toCollectedClaim(keptEntity) } returns kept

        val result = manager.writeUpdates(
            user = user,
            applicableUpdates = updates,
            cause = null
        )

        assertEquals(3, result.count())
        assertTrue(result.contains(created))
        assertTrue(result.contains(updated))
        assertTrue(result.contains(kept))
        assertEquals(createdDate.captured, updatedDate.captured)
    }

    @Test
    fun `writeUpdates - Record the claims it created, updated or deleted as an Update made by the cause`() =
        runTest {
            val userId = UUID.randomUUID()
            val user = mockk<User> { every { id } returns userId }
            val cause = AuditCause.Client("web")
            val createdEntity = mockk<CollectedClaimEntity> {
                every { claim } returns "website"
                every { value } returns "\"https://example.com\""
            }
            val updatedEntity = mockk<CollectedClaimEntity> { every { claim } returns "nickname" }
            val deletedEntity = mockk<CollectedClaimEntity> {
                every { claim } returns "locale"
                every { value } returns "\"fr\""
            }
            val keptEntity = mockk<CollectedClaimEntity> { every { claim } returns "zoneinfo" }
            val updates = listOf(mockk<CollectedClaimUpdate>())

            coEvery { collectedClaimRepository.findByUserId(userId) } returns
                listOf(updatedEntity, deletedEntity, keptEntity)
            coEvery { manager.createMissingClaims(user, any(), updates, any()) } returns listOf(createdEntity)
            coEvery { manager.updateExistingClaims(any(), updates, any()) } returns listOf(updatedEntity)
            coEvery { manager.deleteExistingClaimsUpdatedToNull(any(), updates) } returns listOf(deletedEntity)
            every { collectedClaimMapper.toCollectedClaim(any()) } returns null

            manager.writeUpdates(user = user, applicableUpdates = updates, cause = cause)

            coVerify {
                auditManager.recordUserUpdated(
                    userId,
                    AuditUserChanges(claimsChanged = listOf("locale", "nickname", "website")),
                    cause
                )
            }
        }

    @Test
    fun `writeUpdates - Record no change for a row created or deleted holding no value`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> { every { id } returns userId }
        val createdEntity = mockk<CollectedClaimEntity> {
            every { claim } returns "website"
            every { value } returns null
        }
        val deletedEntity = mockk<CollectedClaimEntity> {
            every { claim } returns "locale"
            every { value } returns null
        }
        val updates = listOf(mockk<CollectedClaimUpdate>())

        coEvery { collectedClaimRepository.findByUserId(userId) } returns listOf(deletedEntity)
        coEvery { manager.createMissingClaims(user, any(), updates, any()) } returns listOf(createdEntity)
        coEvery { manager.updateExistingClaims(any(), updates, any()) } returns emptyList()
        coEvery { manager.deleteExistingClaimsUpdatedToNull(any(), updates) } returns listOf(deletedEntity)
        every { collectedClaimMapper.toCollectedClaim(any()) } returns null

        manager.writeUpdates(user = user, applicableUpdates = updates, cause = AuditCause.Person(userId))

        coVerify { auditManager.recordUserUpdated(userId, AuditUserChanges(claimsChanged = emptyList()), any()) }
    }

    @Test
    fun `writeUpdates - Record nothing where no cause is given`() = runTest {
        val userId = UUID.randomUUID()
        val user = mockk<User> { every { id } returns userId }
        val createdEntity = mockk<CollectedClaimEntity>()
        val updates = listOf(mockk<CollectedClaimUpdate>())

        coEvery { collectedClaimRepository.findByUserId(userId) } returns emptyList()
        coEvery { manager.createMissingClaims(user, any(), updates, any()) } returns listOf(createdEntity)
        coEvery { manager.updateExistingClaims(any(), updates, any()) } returns emptyList()
        coEvery { manager.deleteExistingClaimsUpdatedToNull(any(), updates) } returns emptyList()
        every { collectedClaimMapper.toCollectedClaim(createdEntity) } returns null

        manager.writeUpdates(user = user, applicableUpdates = updates, cause = null)

        coVerify(exactly = 0) { auditManager.recordUserUpdated(any(), any(), any()) }
    }

    @Test
    fun `deleteExistingClaimUpdatedToNull - Delete existing claim`() = runTest {
        val deletedClaim = "delete"
        val toDeleteClaimEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdate(deletedClaim, null)

        coEvery { collectedClaimRepository.deleteAll(listOf(toDeleteClaimEntity)) } returns 1

        val result = manager.deleteExistingClaimsUpdatedToNull(
            existingEntityByClaimMap = mapOf(
                deletedClaim to toDeleteClaimEntity
            ),
            applicableUpdates = listOf(update)
        )

        assertEquals(1, result.count())
        assertSame(toDeleteClaimEntity, result.getOrNull(0))
    }

    @Test
    fun `deleteExistingClaimUpdatedToNull - Do not delete if value for update is not null`() = runTest {
        val updatedClaim = "udpated"
        val updatedEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdateOfValue(mockk())

        coEvery { collectedClaimRepository.deleteAll(emptyList()) } returns 0

        val result = manager.deleteExistingClaimsUpdatedToNull(
            existingEntityByClaimMap = mapOf(
                updatedClaim to updatedEntity
            ),
            applicableUpdates = listOf(update)
        )

        assertEquals(0, result.count())
    }

    @Test
    fun `deleteExistingClaimUpdatedToNull - Do not delete if no update for claim`() = runTest {
        val keptClaim = "kept"
        val keptEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdate("deleted", null)

        coEvery { collectedClaimRepository.deleteAll(emptyList()) } returns 0

        val result = manager.deleteExistingClaimsUpdatedToNull(
            existingEntityByClaimMap = mapOf(
                keptClaim to keptEntity
            ),
            applicableUpdates = listOf(update)
        )

        assertEquals(0, result.count())
    }

    @Test
    fun `updateExistingClaims - Update claim only if value changed`() = runTest {
        val updatedClaim = "update"
        val newValue = "new"
        val newValueOptional = Optional.of<Any>(newValue)
        val toUpdateEntity = mockk<CollectedClaimEntity> {
            every { value } returns "old"
        }
        val update = mockUpdate(updatedClaim, newValueOptional)

        every { collectedClaimUpdateMapper.toValue(Optional.of(newValue)) } answers { newValue }
        every { collectedClaimUpdateMapper.updateEntity(toUpdateEntity, update, collectionDate) } returns toUpdateEntity
        every { collectedClaimRepository.updateAll(listOf(toUpdateEntity)) } returns flowOf(toUpdateEntity)

        val result = manager.updateExistingClaims(
            existingEntityByClaimMap = mapOf(
                updatedClaim to toUpdateEntity
            ),
            applicableUpdates = listOf(update),
            collectionDate = collectionDate
        )

        assertEquals(1, result.count())
        assertSame(toUpdateEntity, result.getOrNull(0))
    }

    @Test
    fun `updateExistingClaims - Do not update claim if value did not change`() = runTest {
        val updatedClaim = "update"
        val updatedClaimValue = "old"
        val newValueOptional = Optional.of<Any>(updatedClaimValue)
        val toUpdateEntity = mockk<CollectedClaimEntity> {
            every { value } returns "old"
        }
        val update = mockUpdate(updatedClaim, newValueOptional)

        every { collectedClaimUpdateMapper.toValue(Optional.of(updatedClaimValue)) } answers { updatedClaimValue }
        every { collectedClaimRepository.updateAll(emptyList()) } returns flowOf()

        val result = manager.updateExistingClaims(
            existingEntityByClaimMap = mapOf(
                updatedClaim to toUpdateEntity
            ),
            applicableUpdates = listOf(update),
            collectionDate = collectionDate
        )

        assertEquals(0, result.count())
    }

    @Test
    fun `updateExistingClaims - Do not change if no update on existing claims`() = runTest {
        val nonUpdatedClaim = "non-updated"
        val nonUpdatedEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdate("updated", mockk())

        coEvery { collectedClaimRepository.updateAll(emptyList()) } returns flowOf()

        val result = manager.updateExistingClaims(
            existingEntityByClaimMap = mapOf(
                nonUpdatedClaim to nonUpdatedEntity
            ),
            applicableUpdates = listOf(update),
            collectionDate = collectionDate
        )

        assertEquals(0, result.count())
    }

    @Test
    fun `createMissingClaims - Create existing claims`() = runTest {
        val userId = UUID.randomUUID()
        val createdClaim = "updated"
        val createdEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdate(createdClaim, mockk())

        every { collectedClaimUpdateMapper.toEntity(userId, null, update, collectionDate) } returns createdEntity
        every { collectedClaimRepository.saveAll(listOf(createdEntity)) } returns flowOf(createdEntity)

        val result = manager.createMissingClaims(
            user = mockk {
                every { id } returns userId
                every { sessionId } returns null
            },
            existingEntityByClaimMap = emptyMap(),
            applicableUpdates = listOf(update),
            collectionDate = collectionDate
        )

        assertEquals(1, result.count())
        assertSame(createdEntity, result.getOrNull(0))
    }

    @Test
    fun `createMissingClaims - Do not create existing claims`() = runTest {
        val updatedClaim = "updated"
        val updatedEntity = mockk<CollectedClaimEntity>()
        val update = mockUpdate(updatedClaim, mockk())

        every { collectedClaimRepository.saveAll(emptyList()) } returns flowOf()

        val result = manager.createMissingClaims(
            user = mockk(),
            existingEntityByClaimMap = mapOf(
                updatedClaim to updatedEntity
            ),
            applicableUpdates = listOf(update),
            collectionDate = collectionDate
        )

        assertEquals(0, result.count())
    }

    @Test
    fun `markClaimsVerified - Date every claim it verifies with one instant`() = runTest {
        val user = committedUser()
        val emailDate = slot<LocalDateTime>()
        val phoneDate = slot<LocalDateTime>()

        every { claimValueMapper.toEntity("ada@example.com") } returns "\"ada@example.com\""
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(
                user.id, EMAIL_CLAIM, "\"ada@example.com\"", capture(emailDate)
            )
        } returns 1
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(
                user.id, PHONE_NUMBER_CLAIM, "\"ada@example.com\"", capture(phoneDate)
            )
        } returns 0

        manager.markClaimsVerified(
            user,
            listOf(mockEmailClaim(), mockk { every { id } returns PHONE_NUMBER_CLAIM }),
            "ada@example.com"
        )

        assertEquals(emailDate.captured, phoneDate.captured)
    }

    @Test
    fun `markClaimsVerified - Record the claims still holding the value as validated by their person`() = runTest {
        val user = committedUser()

        every { claimValueMapper.toEntity("ada@example.com") } returns "\"ada@example.com\""
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(user.id, EMAIL_CLAIM, "\"ada@example.com\"", any())
        } returns 1
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(user.id, PHONE_NUMBER_CLAIM, "\"ada@example.com\"", any())
        } returns 0

        val userId = user.id

        manager.markClaimsVerified(
            user,
            listOf(mockEmailClaim(), mockk { every { id } returns PHONE_NUMBER_CLAIM }),
            "ada@example.com"
        )

        coVerify {
            auditManager.recordUserUpdated(
                userId,
                AuditUserChanges(claimsValidated = listOf(EMAIL_CLAIM)),
                AuditCause.Person(userId)
            )
        }
    }

    @Test
    fun `markClaimsVerified - Record nothing for an account still being signed up`() = runTest {
        val user = mockk<User> {
            every { id } returns UUID.randomUUID()
            every { sessionId } returns UUID.randomUUID()
        }

        every { claimValueMapper.toEntity("ada@example.com") } returns "\"ada@example.com\""
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(user.id, EMAIL_CLAIM, "\"ada@example.com\"", any())
        } returns 1

        manager.markClaimsVerified(user, listOf(mockEmailClaim()), "ada@example.com")

        coVerify(exactly = 0) { auditManager.recordUserUpdated(any(), any(), any()) }
    }

    @Test
    fun `markClaimsVerified - Answer whether a claim still held the value`() = runTest {
        val user = committedUser()

        every { claimValueMapper.toEntity("ada@example.com") } returns "\"ada@example.com\""
        coEvery {
            collectedClaimRepository.updateClaimsToVerified(user.id, EMAIL_CLAIM, "\"ada@example.com\"", any())
        } returns 1
        assertTrue(manager.markClaimsVerified(user, listOf(mockEmailClaim()), "ada@example.com"))

        coEvery {
            collectedClaimRepository.updateClaimsToVerified(user.id, EMAIL_CLAIM, "\"ada@example.com\"", any())
        } returns 0
        assertFalse(manager.markClaimsVerified(user, listOf(mockEmailClaim()), "ada@example.com"))
    }

    @Test
    fun `applyUpdates - Refuse an identifier value another committed account holds`() = runTest {
        val user = committedUser()
        val emailClaim = mockEmailClaim()
        val update = mockUpdateOfClaim(emailClaim, Optional.of(EMAIL))

        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(Optional.of(EMAIL)) } returns FOLDED_EMAIL
        coEvery {
            userManager.findTakenIdentifierOrNull(
                user.id, listOf(EMAIL_CLAIM), mapOf(EMAIL_CLAIM to FOLDED_EMAIL)
            )
        } returns TakenIdentifier(claimId = EMAIL_CLAIM, userId = ownerId)

        // The repository is left unstubbed: reaching the assertion is proof nothing was written.
        val exception = assertThrows<BusinessException> {
            manager.applyUpdates(user, listOf(update))
        }

        assertEquals("user.claims.identifier_taken", exception.detailsId)
        assertEquals(EMAIL_CLAIM, exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
        coVerify { objectLockRepository.lock(LockKey.IdentifierValue(FOLDED_EMAIL).stripe) }
    }

    @Test
    fun `applyUpdates - Write an identifier value no other committed account holds`() = runTest {
        val user = committedUser()
        val emailClaim = mockEmailClaim()
        val update = mockUpdateOfClaim(emailClaim, Optional.of(EMAIL))
        val collectedClaim = mockk<CollectedClaim>()

        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(Optional.of(EMAIL)) } returns FOLDED_EMAIL
        coEvery {
            userManager.findTakenIdentifierOrNull(
                user.id, listOf(EMAIL_CLAIM), mapOf(EMAIL_CLAIM to FOLDED_EMAIL)
            )
        } returns null
        coEvery { manager.writeUpdates(user, listOf(update), null) } returns listOf(collectedClaim)

        val result = manager.applyUpdates(user, listOf(update))

        assertEquals(1, result.count())
        assertSame(collectedClaim, result[0])
        coVerify { objectLockRepository.lock(LockKey.IdentifierValue(FOLDED_EMAIL).stripe) }
    }

    @Test
    fun `applyUpdates - Offer the value under the claim being written, and search every identifier claim`() =
        runTest {
        val user = committedUser()
        val phoneClaim = mockk<EnabledClaim> {
            every { id } returns PHONE_CLAIM
        }
        val update = mockUpdateOfClaim(phoneClaim, Optional.of(EMAIL))

        every { claimManager.listIdentifierClaims() } returns listOf(mockEmailClaim(), phoneClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(Optional.of(EMAIL)) } returns FOLDED_EMAIL
        coEvery {
            userManager.findTakenIdentifierOrNull(
                user.id, listOf(EMAIL_CLAIM, PHONE_CLAIM), mapOf(PHONE_CLAIM to FOLDED_EMAIL)
            )
        } returns TakenIdentifier(claimId = PHONE_CLAIM, userId = ownerId)

        // What the rule answers is passed through as it stands; which rows it counts as a conflict, and
        // which of the account's own it never does, is UserManagerTest's.
        val exception = assertThrows<BusinessException> {
            manager.applyUpdates(user, listOf(update))
        }

        assertEquals("user.claims.identifier_taken", exception.detailsId)
        assertEquals(PHONE_CLAIM, exception.values["claim"])
        assertEquals(ownerId.toString(), exception.values["userId"])
    }

    @Test
    fun `applyUpdates - Ask nothing of an update that touches no identifier claim`() = runTest {
        val user = mockk<User> {
            every { sessionId } returns null
        }
        // The update's value is never read: its claim is not an identifier, so it is filtered out first.
        val update = mockk<CollectedClaimUpdate> {
            every { claim } returns mockk()
        }
        val collectedClaim = mockk<CollectedClaim>()

        every { claimManager.listIdentifierClaims() } returns listOf(mockk())
        coEvery { manager.writeUpdates(user, listOf(update), null) } returns listOf(collectedClaim)

        val result = manager.applyUpdates(user, listOf(update))

        assertEquals(1, result.count())
        assertSame(collectedClaim, result[0])
        coVerify(exactly = 0) { objectLockRepository.lock(any()) }
    }

    @Test
    fun `applyUpdates - Ask nothing at all of a write to a provisional account`() = runTest {
        val user = mockk<User> {
            every { sessionId } returns UUID.randomUUID()
        }
        val update = mockk<CollectedClaimUpdate>()
        val collectedClaim = mockk<CollectedClaim>()

        // The identifier claims are left unstubbed: a provisional write does not even read them.
        coEvery { manager.writeUpdates(user, listOf(update), null) } returns listOf(collectedClaim)

        val result = manager.applyUpdates(user, listOf(update))

        assertEquals(1, result.count())
        assertSame(collectedClaim, result[0])
        coVerify(exactly = 0) { objectLockRepository.lock(any()) }
    }

    @Test
    fun `applyUpdates - Hand the cause to the write to a committed account`() = runTest {
        val user = committedUser()
        val cause = AuditCause.Person(user.id)
        val update = mockk<CollectedClaimUpdate> {
            every { claim } returns mockk()
        }

        every { claimManager.listIdentifierClaims() } returns listOf(mockk())
        coEvery { manager.writeUpdates(user, listOf(update), cause) } returns emptyList()

        manager.applyUpdates(user, listOf(update), cause)
    }

    @Test
    fun `applyUpdates - Hand no cause to the write to a provisional account`() = runTest {
        val user = mockk<User> {
            every { sessionId } returns UUID.randomUUID()
        }
        val update = mockk<CollectedClaimUpdate>()

        coEvery { manager.writeUpdates(user, listOf(update), null) } returns emptyList()

        manager.applyUpdates(user, listOf(update), AuditCause.Person(UUID.randomUUID()))
    }

    @Test
    fun `applyUpdates - Ask nothing of an identifier claim being cleared`() = runTest {
        val user = mockk<User> {
            every { sessionId } returns null
        }
        // The claim's id is never read: the update carries no value, so it is dropped before the check.
        val identifierClaim = mockk<EnabledClaim>()
        val update = mockUpdateOfClaim(identifierClaim, null)
        val collectedClaim = mockk<CollectedClaim>()

        every { claimManager.listIdentifierClaims() } returns listOf(identifierClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(null) } returns null
        coEvery { manager.writeUpdates(user, listOf(update), null) } returns listOf(collectedClaim)

        val result = manager.applyUpdates(user, listOf(update))

        assertEquals(1, result.count())
        assertSame(collectedClaim, result[0])
        coVerify(exactly = 0) { objectLockRepository.lock(any()) }
    }

    @Test
    fun `getFoldedValueOf - Cleans the value under the claim, then folds it to plain text`() {
        // The claim is never named here: spelling a value is a question about the value, not about which
        // claim is asking. The quoting `value` carries is not part of it either.
        val emailClaim = mockk<EnabledClaim>()
        every {
            claimValueValidator.cleanValueForClaimOrNull(emailClaim, " Someone@Example.COM ")
        } returns "Someone@Example.COM"
        every { claimValueMapper.toFoldedValue("Someone@Example.COM") } returns FOLDED_EMAIL

        assertEquals(FOLDED_EMAIL, manager.getFoldedValueOf(emailClaim, " Someone@Example.COM "))
    }

    @Test
    fun `getFoldedValueOf - Answers none where the claim could hold no such value`() {
        val emailClaim = mockk<EnabledClaim>()
        every { claimValueValidator.cleanValueForClaimOrNull(emailClaim, "not-an-address") } returns null

        // The mapper is never reached: a value the claim would refuse matches no row of it either.
        assertNull(manager.getFoldedValueOf(emailClaim, "not-an-address"))
    }

    @Test
    fun `getIdentifierFoldedValuesOf - Spells one value under every identifier claim, by the claim holding it`() {
        val emailClaim = mockEmailClaim()
        val usernameClaim = mockk<EnabledClaim> { every { id } returns "preferred_username" }
        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim, usernameClaim)
        every { claimValueValidator.cleanValueForClaimOrNull(emailClaim, EMAIL) } returns EMAIL
        every { claimValueValidator.cleanValueForClaimOrNull(usernameClaim, EMAIL) } returns EMAIL
        every { claimValueMapper.toFoldedValue(EMAIL) } returns FOLDED_EMAIL

        assertEquals(
            mapOf(EMAIL_CLAIM to FOLDED_EMAIL, "preferred_username" to FOLDED_EMAIL),
            manager.getIdentifierFoldedValuesOf(EMAIL)
        )
    }

    @Test
    fun `getIdentifierFoldedValuesOf - Drops a claim that could hold no such value`() {
        val emailClaim = mockEmailClaim()
        val numberClaim = mockk<EnabledClaim>()
        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim, numberClaim)
        every { claimValueValidator.cleanValueForClaimOrNull(emailClaim, EMAIL) } returns EMAIL
        every { claimValueValidator.cleanValueForClaimOrNull(numberClaim, EMAIL) } returns null
        every { claimValueMapper.toFoldedValue(EMAIL) } returns FOLDED_EMAIL

        // Absent rather than present with nothing: no row of that claim holds a value it would refuse.
        assertEquals(mapOf(EMAIL_CLAIM to FOLDED_EMAIL), manager.getIdentifierFoldedValuesOf(EMAIL))
    }

    @Test
    fun `getIdentifierFoldedValuesIn - Keeps an identifier claim's value, as the rows compare on it`() {
        val emailClaim = mockEmailClaim()
        val update = mockUpdateOfClaim(emailClaim, Optional.of(EMAIL))
        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(Optional.of(EMAIL)) } returns FOLDED_EMAIL

        assertEquals(mapOf(EMAIL_CLAIM to FOLDED_EMAIL), manager.getIdentifierFoldedValuesIn(listOf(update)))
    }

    @Test
    fun `getIdentifierFoldedValuesIn - Drops a claim that is not an identifier one`() {
        every { claimManager.listIdentifierClaims() } returns listOf(mockk())

        // Nothing about the update is stubbed: one whose claim is not in the set is dropped before either
        // its claim id or its value is read, which is the whole of what this holds.
        assertTrue(manager.getIdentifierFoldedValuesIn(listOf(mockk(relaxed = true))).isEmpty())
    }

    @Test
    fun `getIdentifierFoldedValuesIn - Drops an update clearing a claim, which takes no value from anybody`() {
        val emailClaim = mockk<EnabledClaim>()
        every { claimManager.listIdentifierClaims() } returns listOf(emailClaim)
        every { collectedClaimUpdateMapper.toFoldedValue(null) } returns null

        assertTrue(manager.getIdentifierFoldedValuesIn(listOf(mockUpdateOfClaim(emailClaim, null))).isEmpty())
    }

    @Test
    fun `getIdentifierFoldedValuesIn - Answers nothing when the deployment names no identifier claim`() {
        every { claimManager.listIdentifierClaims() } returns emptyList()

        // The updates are never looked at: with no identifier claim configured there is nothing to match
        // them against, and the read below them never runs.
        assertTrue(manager.getIdentifierFoldedValuesIn(listOf(mockk())).isEmpty())
    }

    /** The account a refusal names as holding the value, which reaches an operator and never the person refused. */
    private val ownerId = UUID.randomUUID()

    private fun committedUser(): User = mockk {
        every { id } returns UUID.randomUUID()
        every { sessionId } returns null
    }

    private fun mockEmailClaim(): EnabledClaim = mockk {
        every { id } returns EMAIL_CLAIM
    }

    private fun mockUpdateOfClaim(
        updateClaim: EnabledClaim,
        updateValue: Optional<Any>?
    ): CollectedClaimUpdate = mockUpdateOfValue(updateValue).also { update ->
        every { update.claim } returns updateClaim
    }

    /** An update whose value is read before, and sometimes instead of, the claim it is for. */
    private fun mockUpdateOfValue(updateValue: Optional<Any>?): CollectedClaimUpdate = mockk(relaxed = true) {
        every { value } returns updateValue
    }

    private fun mockUpdate(
        updateClaim: String,
        updateValue: Optional<Any>? = null
    ): CollectedClaimUpdate = mockUpdateOfValue(updateValue).also { update ->
        every { update.claim } returns mockk { every { id } returns updateClaim }
    }

    private companion object {
        const val EMAIL_CLAIM = "email"
        const val PHONE_NUMBER_CLAIM = "phone_number"
        const val PHONE_CLAIM = "phone_number"
        /** The address as somebody wrote it, and the spelling every comparison on it is made in. */
        const val EMAIL = "Someone@Example.com"
        const val FOLDED_EMAIL = "someone@example.com"
    }
}
