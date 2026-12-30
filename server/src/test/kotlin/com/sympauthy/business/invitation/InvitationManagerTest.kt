package com.sympauthy.business.invitation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.ClaimAclTokenDoors
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimValueValidator
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.business.user.UserStatus
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.InvitationAdvancedConfig
import com.sympauthy.data.invitation.InvitationEntity
import com.sympauthy.data.invitation.InvitationRepository
import io.mockk.*
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InvitationManagerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var claimValueValidator: ClaimValueValidator

    @MockK
    lateinit var collectedClaimManager: com.sympauthy.business.claim.CollectedClaimManager

    @MockK
    lateinit var userManager: UserManager


    @MockK
    lateinit var invitationRepository: InvitationRepository

    @MockK
    lateinit var invitationHashGenerator: InvitationHashGenerator

    @MockK
    lateinit var invitationTokenGenerator: InvitationTokenGenerator

    @MockK
    lateinit var invitationMapper: InvitationMapper

    @MockK
    lateinit var uncheckedAdvancedConfig: AdvancedConfig

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var manager: InvitationManager

    private companion object {
        const val AUDIENCE = "default"
        const val OTHER_AUDIENCE = "billing"
        val NOW: LocalDateTime = LocalDateTime.parse("2026-10-16T12:00:00")
    }

    private val expirationConfig = InvitationAdvancedConfig(
        tokenLengthInBytes = 32,
        defaultExpiration = Duration.ofDays(7),
        maxExpiration = Duration.ofDays(30),
        hashConfig = mockk()
    )

    /**
     * A claim as [InvitationManager.validateAndCleanClaims] asks after it: which audience it is for. Its value
     * is the validator's business. [audienceId] null is every audience's claim.
     */
    private fun createClaim(audienceId: String? = null): EnabledClaim = mockk {
        every { belongsToAudience(any()) } answers { audienceId == null || audienceId == firstArg() }
    }

    /**
     * A claim as [InvitationManager.applyInvitationClaims] asks after it, reading the text the invitation
     * stored back under it — which is how a value recovers the type it was cleaned to when the invitation
     * was written.
     */
    private fun createStoredClaim(
        audienceId: String? = null,
        id: String? = null,
        collectedInFlowOnConsent: Boolean? = null
    ): EnabledClaim = mockk {
        every { belongsToAudience(any()) } answers { audienceId == null || audienceId == firstArg() }
        id?.let { every { this@mockk.id } returns it }
        collectedInFlowOnConsent?.let { every { this@mockk.collectedInFlowOnConsent } returns it }
    }

    private fun noIdentifierClaims() {
        every { claimManager.listIdentifierClaims() } returns emptyList()
    }

    /**
     * The claim reading the text an invitation stored back as the value it was cleaned to, which is how a
     * value recovers the type it lost to the invitation's own column.
     */
    private fun cleansStoredTextOf(claim: EnabledClaim) {
        every { claimValueValidator.cleanValueForClaimOrNull(claim, any()) } answers { secondArg() }
    }

    /** An account the flow is still signing up, which an invitation may give an identifier claim. */
    private fun provisionalUser(): User = mockk()

    /** A committed account an invitation is spent on. */
    private fun committedUser() =
        User(id = UUID.randomUUID(), status = UserStatus.ENABLED, creationDate = NOW, sessionId = null)

    private fun audience(id: String, invitationEnabled: Boolean = true): Audience =
        Audience(
            id = id,
            tokenAudience = id,
            invitationEnabled = invitationEnabled,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )

    private fun createInvitation(
        id: UUID = UUID.randomUUID(),
        audienceId: String = "default",
        status: InvitationStatus = InvitationStatus.PENDING,
        claims: Map<String, String>? = null,
        lockedClaims: List<String> = emptyList()
    ): Invitation {
        return Invitation(
            id = id,
            audienceId = audienceId,
            tokenPrefix = "abcd1234",
            claims = claims,
            lockedClaims = lockedClaims,
            note = null,
            status = status,
            createdBy = InvitationActor.Admin(UUID.randomUUID()),
            consumedByUserId = null,
            createdAt = LocalDateTime.now(),
            expiresAt = LocalDateTime.now().plusDays(7),
            consumedAt = null,
            revokedAt = null,
            revokedBy = null,
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["2026-10-16T12:00:00", "2026-10-16T11:59:59", "-5000-01-01T00:00:00"])
    fun `resolveExpiresAt - Refuse a date that is not after the creation`(requested: String) {
        val requestedExpiresAt = LocalDateTime.parse(requested)

        val exception = assertThrows<BusinessException> {
            manager.resolveExpiresAt(NOW, requestedExpiresAt, expirationConfig)
        }
        assertEquals("invitation.expires_at.past", exception.detailsId)
        assertEquals(requestedExpiresAt.toString(), exception.values["expiresAt"])
        assertTrue(exception.recoverable)
    }

    @Test
    fun `resolveExpiresAt - Keep a date within the maximum`() {
        val requested = NOW.plusDays(3)

        assertEquals(requested, manager.resolveExpiresAt(NOW, requested, expirationConfig))
    }

    @Test
    fun `resolveExpiresAt - Bring a date beyond the maximum back to it`() {
        assertEquals(NOW.plusDays(30), manager.resolveExpiresAt(NOW, NOW.plusDays(31), expirationConfig))
    }

    @Test
    fun `resolveExpiresAt - Expire after the default when no date is asked for`() {
        assertEquals(NOW.plusDays(7), manager.resolveExpiresAt(NOW, null, expirationConfig))
    }

    @Test
    fun `resolveExpiresAt - Truncate a requested date to microseconds`() {
        val requested = LocalDateTime.parse("2026-10-20T00:00:00.123456789")

        assertEquals(
            LocalDateTime.parse("2026-10-20T00:00:00.123456"),
            manager.resolveExpiresAt(NOW, requested, expirationConfig)
        )
    }

    @Test
    fun `validateAndCleanClaims - Return null when claims are null`() {
        val result = manager.validateAndCleanClaims(null, AUDIENCE, null)
        assertNull(result)
    }

    @Test
    fun `validateAndCleanClaims - Return input when claims are empty`() {
        val result = manager.validateAndCleanClaims(emptyMap(), AUDIENCE, null)
        assertTrue(result.isNullOrEmpty())
    }

    @Test
    fun `validateAndCleanClaims - Throw when claim does not exist`() {
        every { claimManager.findByIdOrNull("unknown_claim") } returns null

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(mapOf("unknown_claim" to "value"), AUDIENCE, null)
        }
        assertEquals("invitation.unknown_claim", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `validateAndCleanClaims - Validate claim value against type`() {
        val claim = createClaim()
        every { claimManager.findByIdOrNull("my_boolean") } returns claim
        every { claimValueValidator.validateAndCleanValueForClaim(claim, "not_a_boolean") } throws
                BusinessException(recoverable = true, detailsId = "user.claim_value_validator.invalid_boolean")

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(mapOf("my_boolean" to "not_a_boolean"), AUDIENCE, null)
        }
        assertEquals("user.claim_value_validator.invalid_boolean", exception.detailsId)
    }

    @Test
    fun `validateAndCleanClaims - Return cleaned values`() {
        val claim = createClaim()
        every { claimManager.findByIdOrNull("my_boolean") } returns claim
        every { claimValueValidator.validateAndCleanValueForClaim(claim, "TRUE") } returns Optional.of("true")

        val result = manager.validateAndCleanClaims(mapOf("my_boolean" to "TRUE"), AUDIENCE, null)
        assertEquals(mapOf("my_boolean" to "true"), result)
    }

    @Test
    fun `validateAndCleanClaims - Throw when client does not have write access to claim`() {
        val claim = createClaim()
        every { claimManager.findByIdOrNull("custom_role") } returns claim
        noIdentifierClaims()
        val doors = mockk<ClaimAclTokenDoors> {
            every { canBeWrittenByClient(claim) } returns false
        }

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(
                mapOf("custom_role" to "admin"),
                AUDIENCE,
                doors
            )
        }
        assertEquals("invitation.claim_not_writable", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `validateAndCleanClaims - Accept an identifier claim whatever the doors open`() {
        val email = createClaim()
        every { claimManager.findByIdOrNull("email") } returns email
        every { claimManager.listIdentifierClaims() } returns listOf(email)
        every { claimValueValidator.validateAndCleanValueForClaim(email, "Jane@Enterprise.com") } returns
            Optional.of("jane@enterprise.com")
        val doors = mockk<ClaimAclTokenDoors>()

        val result = manager.validateAndCleanClaims(mapOf("email" to "Jane@Enterprise.com"), AUDIENCE, doors)

        assertEquals(mapOf("email" to "jane@enterprise.com"), result)
        verify(exactly = 0) { doors.canBeWrittenByClient(any()) }
    }

    @Test
    fun `validateAndCleanClaims - Refuse an identifier claim value the claim refuses`() {
        val email = createClaim()
        every { claimManager.findByIdOrNull("email") } returns email
        every { claimManager.listIdentifierClaims() } returns listOf(email)
        every { claimValueValidator.validateAndCleanValueForClaim(email, "not-an-email") } throws
            BusinessException(recoverable = true, detailsId = "user.claim_value_validator.invalid_email")

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(mapOf("email" to "not-an-email"), AUDIENCE, mockk())
        }
        assertEquals("user.claim_value_validator.invalid_email", exception.detailsId)
    }

    @Test
    fun `validateAndCleanClaims - Throw when the claim is restricted to another audience`() {
        val claim = createClaim(audienceId = OTHER_AUDIENCE)
        every { claimManager.findByIdOrNull("custom_tier") } returns claim
        val doors = mockk<ClaimAclTokenDoors>()

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(
                mapOf("custom_tier" to "gold"),
                AUDIENCE,
                doors
            )
        }
        assertEquals("invitation.claim_of_another_audience", exception.detailsId)
        assertTrue(exception.recoverable)
        verify(exactly = 0) { doors.canBeWrittenByClient(any()) }
    }

    @Test
    fun `validateAndCleanClaims - Throw when the claim is of another audience and no ACL applies`() {
        val claim = createClaim(audienceId = OTHER_AUDIENCE)
        every { claimManager.findByIdOrNull("custom_tier") } returns claim

        val exception = assertThrows<BusinessException> {
            manager.validateAndCleanClaims(mapOf("custom_tier" to "gold"), AUDIENCE, null)
        }
        assertEquals("invitation.claim_of_another_audience", exception.detailsId)
    }

    @Test
    fun `validateAndCleanClaims - Accept a claim restricted to the invitation's own audience`() {
        val claim = createClaim(audienceId = AUDIENCE)
        every { claimManager.findByIdOrNull("custom_tier") } returns claim
        every { claimValueValidator.validateAndCleanValueForClaim(claim, "gold") } returns Optional.of("gold")

        val result = manager.validateAndCleanClaims(mapOf("custom_tier" to "gold"), AUDIENCE, null)

        assertEquals(mapOf("custom_tier" to "gold"), result)
    }

    @Test
    fun `validateAndCleanClaims - Skip ACL check when the doors are null`() {
        val claim = createClaim()
        every { claimManager.findByIdOrNull("custom_role") } returns claim
        every { claimValueValidator.validateAndCleanValueForClaim(claim, "admin") } returns Optional.of("admin")

        val result = manager.validateAndCleanClaims(mapOf("custom_role" to "admin"), AUDIENCE, null)

        assertEquals(mapOf("custom_role" to "admin"), result)
    }

    private fun mockTokenLookup(rawToken: String, invitation: Invitation) {
        val tokenBytes = byteArrayOf(1, 2, 3)
        val lookupHash = byteArrayOf(4, 5, 6)
        val salt = byteArrayOf(7, 8, 9)
        val hashedToken = byteArrayOf(10, 11, 12)
        val entity = mockk<InvitationEntity> {
            every { this@mockk.salt } returns salt
            every { this@mockk.hashedToken } returns hashedToken
        }

        every { invitationTokenGenerator.decode(rawToken) } returns tokenBytes
        every { invitationHashGenerator.computeLookupHash(tokenBytes) } returns lookupHash
        coEvery { invitationRepository.findByTokenLookupHash(lookupHash) } returns entity
        coEvery { invitationHashGenerator.verify(tokenBytes, salt, hashedToken) } returns true
        every { invitationMapper.toInvitation(entity) } returns invitation
    }

    @Test
    fun `createInvitation - Refuse an audience that does not enable invitations before checking anything else`() =
        runTest {
            val exception = assertThrows<BusinessException> {
                manager.createInvitation(
                    audience = audience(AUDIENCE, invitationEnabled = false),
                    claims = mapOf("unknown_claim" to "value"),
                    lockedClaims = listOf("unassigned_claim"),
                    note = null,
                    expiresAt = NOW,
                    createdBy = InvitationActor.Admin(UUID.randomUUID())
                )
            }
            assertEquals("invitation.disabled", exception.detailsId)
            assertTrue(exception.recoverable)
            coVerify(exactly = 0) { invitationRepository.save(any()) }
        }

    @Test
    fun `getInvitationDisabledOrNull - Refuse for good where an invitation is already bound`() {
        val refusal = manager.getInvitationDisabledOrNull(audience(AUDIENCE, invitationEnabled = false), false)

        assertEquals("invitation.disabled", refusal?.detailsId)
        assertEquals(AUDIENCE, refusal?.values?.get("audience"))
        assertFalse(refusal!!.recoverable)
    }

    @Test
    fun `getInvitationDisabledOrNull - Answer nothing where the audience enables invitations`() {
        assertNull(manager.getInvitationDisabledOrNull(audience(AUDIENCE), false))
    }

    @Test
    fun `validateToken - Return invitation when valid`() = runTest {
        val invitation = createInvitation(audienceId = "default")
        mockTokenLookup("validToken", invitation)

        val result = manager.validateToken("validToken", audience(AUDIENCE))
        assertEquals(invitation, result)
    }

    @Test
    fun `validateToken - Throw before reading the token when the audience does not enable invitations`() = runTest {
        val exception = assertThrows<BusinessException> {
            manager.validateToken("validToken", audience(AUDIENCE, invitationEnabled = false))
        }
        assertEquals("invitation.disabled", exception.detailsId)
        assertEquals(AUDIENCE, exception.values["audience"])
        verify(exactly = 0) { invitationTokenGenerator.decode(any()) }
    }

    @Test
    fun `validateToken - Throw when token not found`() = runTest {
        val rawToken = "unknownToken"
        val tokenBytes = byteArrayOf(1, 2, 3)

        every { invitationTokenGenerator.decode(rawToken) } returns tokenBytes
        every { invitationHashGenerator.computeLookupHash(tokenBytes) } returns byteArrayOf(4)
        coEvery { invitationRepository.findByTokenLookupHash(byteArrayOf(4)) } returns null

        val exception = assertThrows<BusinessException> {
            manager.validateToken(rawToken, audience(AUDIENCE))
        }
        assertEquals("invitation.invalid_token", exception.detailsId)
    }

    @Test
    fun `validateToken - Throw when invitation is consumed`() = runTest {
        val invitation = createInvitation(status = InvitationStatus.CONSUMED)
        mockTokenLookup("consumedToken", invitation)

        val exception = assertThrows<BusinessException> {
            manager.validateToken("consumedToken", audience(AUDIENCE))
        }
        assertEquals("invitation.already_consumed", exception.detailsId)
    }

    @Test
    fun `validateToken - Throw when invitation is revoked`() = runTest {
        val invitation = createInvitation(status = InvitationStatus.REVOKED)
        mockTokenLookup("revokedToken", invitation)

        val exception = assertThrows<BusinessException> {
            manager.validateToken("revokedToken", audience(AUDIENCE))
        }
        assertEquals("invitation.revoked", exception.detailsId)
    }

    @Test
    fun `validateToken - Throw when invitation is expired`() = runTest {
        val invitation = createInvitation(status = InvitationStatus.EXPIRED)
        mockTokenLookup("expiredToken", invitation)

        val exception = assertThrows<BusinessException> {
            manager.validateToken("expiredToken", audience(AUDIENCE))
        }
        assertEquals("invitation.expired", exception.detailsId)
    }

    @Test
    fun `validateToken - Throw when audience does not match`() = runTest {
        val invitation = createInvitation(audienceId = "admin")
        mockTokenLookup("validToken", invitation)

        val exception = assertThrows<BusinessException> {
            manager.validateToken("validToken", audience(AUDIENCE))
        }
        assertEquals("invitation.audience_mismatch", exception.detailsId)
    }

    @Test
    fun `revokeInvitation - Mark the invitation revoked by whoever revokes it`() = runTest {
        val pending = createInvitation()
        val revoked = createInvitation(id = pending.id, status = InvitationStatus.REVOKED)
        val entity = mockk<InvitationEntity>()

        coEvery { invitationRepository.revokeIfPending(pending.id, any(), "CLIENT", "client") } returns 1
        coEvery { invitationRepository.findById(pending.id) } returns entity
        every { invitationMapper.toInvitation(entity) } returns revoked

        assertSame(revoked, manager.revokeInvitation(pending, InvitationActor.Client("client")))
    }

    @Test
    fun `findByCreatedBy - Read the invitations of the kind and the identifier the actor names`() = runTest {
        val invitation = createInvitation()
        val entity = mockk<InvitationEntity>()

        coEvery { invitationRepository.findByCreatedByAndCreatedById("CLIENT", "client") } returns listOf(entity)
        every { invitationMapper.toInvitation(entity) } returns invitation

        assertEquals(listOf(invitation), manager.findByCreatedBy(InvitationActor.Client("client")))
    }

    @Test
    fun `revokeInvitation - Refuse an invitation a sign-up consumed since its caller read it`() = runTest {
        val pending = createInvitation()
        val consumed = createInvitation(id = pending.id, status = InvitationStatus.CONSUMED)
        val entity = mockk<InvitationEntity>()

        coEvery { invitationRepository.revokeIfPending(pending.id, any(), any(), any()) } returns 0
        coEvery { invitationRepository.findById(pending.id) } returns entity
        every { invitationMapper.toInvitation(entity) } returns consumed

        val exception = assertThrows<BusinessException> {
            manager.revokeInvitation(pending, InvitationActor.Client("client"))
        }

        assertEquals("invitation.cannot_revoke", exception.detailsId)
        assertEquals("description.invitation.cannot_revoke", exception.descriptionId)
        assertEquals("CONSUMED", exception.values["status"])
    }

    @Test
    fun `applyInvitationClaims - Apply the claims to the user without consuming the invitation`() = runTest {
        val invitationId = UUID.randomUUID()
        val invitation = createInvitation(
            id = invitationId,
            claims = mapOf("custom_role" to "admin")
        )
        val claim = createStoredClaim(collectedInFlowOnConsent = false)
        cleansStoredTextOf(claim)
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("custom_role") } returns claim
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == claim }) }
        coVerify(exactly = 0) { invitationRepository.consumeIfPending(any(), any(), any()) }
    }

    @Test
    fun `applyInvitationClaims - Do nothing when the invitation carries no claim`() = runTest {
        val invitationId = UUID.randomUUID()
        val invitation = createInvitation(id = invitationId, claims = null)
        noIdentifierClaims()

        manager.applyInvitationClaims(invitation, mockk())

        coVerify(exactly = 0) { collectedClaimManager.update(any(), any()) }
    }

    @Test
    fun `applyInvitationClaims - Skip a claim the audience lost since the invitation was created`() = runTest {
        val invitationId = UUID.randomUUID()
        val invitation = createInvitation(
            id = invitationId,
            audienceId = AUDIENCE,
            claims = mapOf("custom_region" to "eu-west", "custom_tier" to "gold")
        )
        val ownClaim = createStoredClaim(audienceId = AUDIENCE, collectedInFlowOnConsent = false)
        cleansStoredTextOf(ownClaim)
        val otherAudienceClaim = createStoredClaim(audienceId = OTHER_AUDIENCE)
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("custom_region") } returns ownClaim
        every { claimManager.findByIdOrNull("custom_tier") } returns otherAudienceClaim
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == ownClaim }) }
    }

    @Test
    fun `applyInvitationClaims - Leave alone a value the claim no longer accepts`() = runTest {
        // The configuration moved under the invitation. Writing the text as it stands would give the
        // account a value no read of that claim could match.
        val invitationId = UUID.randomUUID()
        val invitation = createInvitation(id = invitationId, claims = mapOf("custom_role" to "admin"))
        val claim = createStoredClaim(collectedInFlowOnConsent = false)
        every { claimValueValidator.cleanValueForClaimOrNull(claim, "admin") } returns null
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("custom_role") } returns claim

        manager.applyInvitationClaims(invitation, user)

        coVerify(exactly = 0) { collectedClaimManager.update(any(), any()) }
    }

    @Test
    fun `applyInvitationClaims - Skip unknown claims`() = runTest {
        val invitationId = UUID.randomUUID()
        val invitation = createInvitation(
            id = invitationId,
            claims = mapOf("known" to "value", "unknown" to "value")
        )
        val knownClaim = createStoredClaim(collectedInFlowOnConsent = false)
        cleansStoredTextOf(knownClaim)
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("known") } returns knownClaim
        every { claimManager.findByIdOrNull("unknown") } returns null
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == knownClaim }) }
    }

    @Test
    fun `applyInvitationClaims - Leave a consentable claim it does not lock to the claims step`() = runTest {
        val invitation = createInvitation(claims = mapOf("given_name" to "Jane", "custom_role" to "admin"))
        val givenName = createStoredClaim(id = "given_name", collectedInFlowOnConsent = true)
        val customRole = createStoredClaim(collectedInFlowOnConsent = false)
        cleansStoredTextOf(givenName)
        cleansStoredTextOf(customRole)
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("given_name") } returns givenName
        every { claimManager.findByIdOrNull("custom_role") } returns customRole
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == customRole }) }
    }

    @Test
    fun `applyInvitationClaims - Write a consentable claim it locks`() = runTest {
        val invitation = createInvitation(claims = mapOf("given_name" to "Jane"), lockedClaims = listOf("given_name"))
        val givenName = createStoredClaim(id = "given_name", collectedInFlowOnConsent = true)
        cleansStoredTextOf(givenName)
        val user = provisionalUser()
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("given_name") } returns givenName
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == givenName }) }
    }

    @Test
    fun `applyInvitationClaims - Leave an identifier claim it does not lock to the sign-up`() = runTest {
        val invitation = createInvitation(claims = mapOf("email" to "jane@enterprise.com"))
        val email = createStoredClaim(id = "email")
        cleansStoredTextOf(email)
        val user = provisionalUser()

        every { claimManager.listIdentifierClaims() } returns listOf(email)
        every { claimManager.findByIdOrNull("email") } returns email

        manager.applyInvitationClaims(invitation, user)

        coVerify(exactly = 0) { collectedClaimManager.update(any(), any()) }
    }

    @Test
    fun `applyInvitationClaims - Write an identifier claim it locks`() = runTest {
        val invitation = createInvitation(
            claims = mapOf("email" to "jane@enterprise.com"),
            lockedClaims = listOf("email")
        )
        val email = createStoredClaim(id = "email")
        cleansStoredTextOf(email)
        val user = provisionalUser()

        every { claimManager.listIdentifierClaims() } returns listOf(email)
        every { claimManager.findByIdOrNull("email") } returns email
        coEvery { collectedClaimManager.update(user, any()) } returns emptyList()

        manager.applyInvitationClaims(invitation, user)

        coVerify { collectedClaimManager.update(user, match { it.size == 1 && it[0].claim == email }) }
    }

    @Test
    fun `getProposedClaims - Answer the identifier and consentable claims it does not lock, with their value`() {
        val invitation = createInvitation(
            claims = mapOf(
                "email" to "jane@enterprise.com",
                "given_name" to "Jane",
                "family_name" to "Doe",
                "custom_role" to "admin"
            ),
            lockedClaims = listOf("family_name")
        )
        val email = createStoredClaim(id = "email")
        val givenName = createStoredClaim(id = "given_name", collectedInFlowOnConsent = true)
        val familyName = createStoredClaim(id = "family_name", collectedInFlowOnConsent = true)
        val customRole = createStoredClaim(collectedInFlowOnConsent = false)
        listOf(email, givenName, familyName, customRole).forEach(::cleansStoredTextOf)

        every { claimManager.listIdentifierClaims() } returns listOf(email)
        every { claimManager.findByIdOrNull("email") } returns email
        every { claimManager.findByIdOrNull("given_name") } returns givenName
        every { claimManager.findByIdOrNull("family_name") } returns familyName
        every { claimManager.findByIdOrNull("custom_role") } returns customRole

        val proposedClaims = manager.getProposedClaims(invitation)

        assertEquals(
            listOf(
                ProposedClaim(claim = email, value = "jane@enterprise.com"),
                ProposedClaim(claim = givenName, value = "Jane")
            ),
            proposedClaims
        )
    }

    @Test
    fun `getProposedClaims - Propose no value the claim no longer accepts`() {
        val invitation = createInvitation(claims = mapOf("birthdate" to "yesterday"))
        val birthdate = createStoredClaim(id = "birthdate", collectedInFlowOnConsent = true)
        noIdentifierClaims()

        every { claimManager.findByIdOrNull("birthdate") } returns birthdate
        every { claimValueValidator.cleanValueForClaimOrNull(birthdate, "yesterday") } returns null

        assertEquals(emptyList<ProposedClaim>(), manager.getProposedClaims(invitation))
    }

    @Test
    fun `validateLockedClaims - Answer none when the invitation locks nothing`() {
        assertEquals(emptyList<String>(), manager.validateLockedClaims(null, mapOf("email" to "a@example.com")))
    }

    @Test
    fun `validateLockedClaims - Answer each locked claim once`() {
        val claims = mapOf("email" to "a@example.com", "given_name" to "Jane")

        val locked = manager.validateLockedClaims(listOf("email", "given_name", "email"), claims)

        assertEquals(listOf("email", "given_name"), locked)
    }

    @Test
    fun `validateLockedClaims - Refuse a claim the invitation does not pre-assign`() {
        val exception = assertThrows<BusinessException> {
            manager.validateLockedClaims(listOf("given_name"), mapOf("department" to "sales"))
        }

        assertEquals("invitation.locked_claim_not_assigned", exception.detailsId)
        assertTrue(exception.recoverable)
        assertEquals("given_name", exception.values["claim"])
    }

    @Test
    fun `validateLockedClaims - Refuse a claim pre-assigned a blank value`() {
        val exception = assertThrows<BusinessException> {
            manager.validateLockedClaims(listOf("given_name"), mapOf("given_name" to " "))
        }

        assertEquals("invitation.locked_claim_not_assigned", exception.detailsId)
    }

    @Test
    fun `validateLockedClaims - Refuse a lock when the invitation pre-assigns nothing`() {
        val exception = assertThrows<BusinessException> {
            manager.validateLockedClaims(listOf("email"), null)
        }

        assertEquals("invitation.locked_claim_not_assigned", exception.detailsId)
    }

    @Test
    fun `getLockedClaims - Answer the locked claims with the value the account receives`() {
        val invitation = createInvitation(
            claims = mapOf("email" to "jane@enterprise.com", "given_name" to "Jane"),
            lockedClaims = listOf("email")
        )
        val email = mockk<EnabledClaim> {
            every { id } returns "email"
            every { belongsToAudience(AUDIENCE) } returns true
        }
        every { claimManager.findByIdOrNull("email") } returns email
        cleansStoredTextOf(email)

        val lockedClaims = manager.getLockedClaims(invitation)

        assertEquals(listOf(LockedClaim(claim = email, value = "jane@enterprise.com")), lockedClaims)
    }

    @Test
    fun `getLockedClaims - Ignore the lock of a value the claim no longer accepts`() {
        val invitation = createInvitation(claims = mapOf("email" to "jane"), lockedClaims = listOf("email"))
        val email = mockk<EnabledClaim> {
            every { belongsToAudience(AUDIENCE) } returns true
        }
        every { claimManager.findByIdOrNull("email") } returns email
        every { claimValueValidator.cleanValueForClaimOrNull(email, "jane") } returns null

        assertEquals(emptyList<LockedClaim>(), manager.getLockedClaims(invitation))
    }

    @Test
    fun `getLockedClaims - Ignore the lock of a claim the audience lost`() {
        val invitation = createInvitation(claims = mapOf("custom_tier" to "gold"), lockedClaims = listOf("custom_tier"))
        every { claimManager.findByIdOrNull("custom_tier") } returns createStoredClaim(audienceId = OTHER_AUDIENCE)

        assertEquals(emptyList<LockedClaim>(), manager.getLockedClaims(invitation))
    }

    @Test
    fun `getLockedClaims - Read no claim when the invitation locks none`() {
        val invitation = createInvitation(claims = mapOf("email" to "jane@enterprise.com"))

        assertEquals(emptyList<LockedClaim>(), manager.getLockedClaims(invitation))
        verify(exactly = 0) { claimManager.findByIdOrNull(any()) }
    }

    @Test
    fun `consumeInvitation - Mark the invitation consumed by the user`() = runTest {
        val pending = createInvitation()
        val consumed = createInvitation(id = pending.id, status = InvitationStatus.CONSUMED)
        val user = committedUser()
        val entity = mockk<InvitationEntity>()

        coJustRun { userManager.checkPromoted(user.id) }
        coEvery {
            invitationRepository.consumeIfPending(pending.id, user.id, any())
        } returns 1
        coEvery { invitationRepository.findById(pending.id) } returns entity
        every { invitationMapper.toInvitation(entity) } returns consumed

        assertSame(consumed, manager.consumeInvitation(pending, user))
        coVerify { userManager.checkPromoted(user.id) }
    }

    @Test
    fun `consumeInvitation - Refuse when another flow has already taken the invitation`() = runTest {
        val pending = createInvitation()
        val user = committedUser()

        coJustRun { userManager.checkPromoted(user.id) }
        coEvery {
            invitationRepository.consumeIfPending(pending.id, user.id, any())
        } returns 0

        val exception = assertThrows<BusinessException> {
            manager.consumeInvitation(pending, user)
        }

        assertEquals("invitation.already_consumed", exception.detailsId)
        assertFalse(exception.recoverable)
        coVerify(exactly = 0) { invitationRepository.findById(any()) }
    }
}
