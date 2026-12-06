package com.sympauthy.business.invitation.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.consent.manager.ConsentManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.InvitationActor
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.config.ConfigReadiness
import com.sympauthy.config.invitation.BootstrapInvitation
import com.sympauthy.config.invitation.BootstrapInvitationsConfig
import com.sympauthy.config.invitation.DisabledBootstrapInvitationsConfig
import com.sympauthy.config.invitation.EnabledBootstrapInvitationsConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class BootstrapInvitationManagerTest {

    @MockK
    lateinit var configReadiness: ConfigReadiness

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var consentManager: ConsentManager

    private val bootstrapInvitation = BootstrapInvitation(
        id = "first-admin",
        audience = Audience(id = "default", tokenAudience = "https://default.example.com"),
        urlTemplate = null,
        claims = null,
        lockedClaims = emptyList(),
        note = null
    )

    /** The subject is built per test: the configuration it reads is what each case varies. */
    private fun manager(config: BootstrapInvitationsConfig) = BootstrapInvitationManager(
        bootstrapInvitationsConfig = config,
        configReadiness = configReadiness,
        invitationManager = invitationManager,
        consentManager = consentManager
    )

    private fun invitation(
        createdBy: InvitationActor,
        status: InvitationStatus = InvitationStatus.PENDING
    ) = Invitation(
        id = UUID.randomUUID(),
        audienceId = "default",
        tokenPrefix = "abcd1234",
        claims = null,
        lockedClaims = emptyList(),
        note = null,
        status = status,
        createdBy = createdBy,
        consumedByUserId = null,
        createdAt = LocalDateTime.now(),
        expiresAt = LocalDateTime.now().plusDays(7),
        consumedAt = null,
        revokedAt = null,
        revokedBy = null,
    )

    private fun expectNoInvitationCreated() {
        coVerify(exactly = 0) {
            invitationManager.createInvitation(any(), any(), any(), any(), any(), any(), any())
            invitationManager.revokeInvitation(any(), any())
        }
    }

    @Test
    fun `onApplicationEvent - Creates the invitation when the configuration has no error`() {
        coEvery { configReadiness.getConfigurationErrors() } returns emptyList()
        coEvery { consentManager.findActiveConsentsByAudience("default") } returns emptyList()
        coEvery { invitationManager.findByAudienceId("default") } returns emptyList()
        coEvery {
            invitationManager.createInvitation(any(), any(), any(), any(), any(), any(), any())
        } returns (mockk<Invitation>() to "rawToken")

        manager(EnabledBootstrapInvitationsConfig(listOf(bootstrapInvitation))).onApplicationEvent(mockk())

        coVerify {
            invitationManager.createInvitation(
                audience = bootstrapInvitation.audience,
                claims = null,
                lockedClaims = emptyList(),
                note = "Bootstrap invitation 'first-admin'",
                expiresAt = null,
                createdBy = InvitationActor.Bootstrap("first-admin"),
                doors = any()
            )
        }
    }

    @Test
    fun `onApplicationEvent - Creates nothing when the configuration has errors`() {
        coEvery { configReadiness.getConfigurationErrors() } returns listOf(Exception("Invalid provider"))

        manager(EnabledBootstrapInvitationsConfig(listOf(bootstrapInvitation))).onApplicationEvent(mockk())

        coVerify(exactly = 0) { consentManager.findActiveConsentsByAudience(any()) }
        expectNoInvitationCreated()
    }

    @Test
    fun `onApplicationEvent - Creates nothing when the bootstrap section itself is invalid`() {
        coEvery { configReadiness.getConfigurationErrors() } returns listOf(Exception("Unknown audience"))

        assertDoesNotThrow {
            manager(DisabledBootstrapInvitationsConfig(emptyList())).onApplicationEvent(mockk())
        }
        expectNoInvitationCreated()
    }

    @Test
    fun `onApplicationEvent - Reads no configuration when no bootstrap invitation is configured`() {
        manager(EnabledBootstrapInvitationsConfig(emptyList())).onApplicationEvent(mockk())

        coVerify(exactly = 0) { configReadiness.getConfigurationErrors() }
        expectNoInvitationCreated()
    }

    @Test
    fun `onApplicationEvent - Creates nothing when a user already consented for the audience`() {
        coEvery { configReadiness.getConfigurationErrors() } returns emptyList()
        coEvery { consentManager.findActiveConsentsByAudience("default") } returns listOf(mockk())

        manager(EnabledBootstrapInvitationsConfig(listOf(bootstrapInvitation))).onApplicationEvent(mockk())

        expectNoInvitationCreated()
    }

    @Test
    fun `onApplicationEvent - Revokes its previous invitation and one of a removed key before creating its own`() {
        val previous = invitation(createdBy = InvitationActor.Bootstrap("first-admin"))
        val ofRemovedKey = invitation(createdBy = InvitationActor.Bootstrap("removed-admin"))
        val consumed = invitation(
            createdBy = InvitationActor.Bootstrap("first-admin"),
            status = InvitationStatus.CONSUMED
        )
        val fromAdmin = invitation(createdBy = InvitationActor.Admin(UUID.randomUUID()))
        coEvery { configReadiness.getConfigurationErrors() } returns emptyList()
        coEvery { consentManager.findActiveConsentsByAudience("default") } returns emptyList()
        coEvery {
            invitationManager.findByAudienceId("default")
        } returns listOf(previous, ofRemovedKey, consumed, fromAdmin)
        listOf(previous, ofRemovedKey).forEach {
            coEvery { invitationManager.revokeInvitation(it, InvitationActor.Bootstrap("first-admin")) } returns mockk()
        }
        coEvery {
            invitationManager.createInvitation(any(), any(), any(), any(), any(), any(), any())
        } returns (mockk<Invitation>() to "rawToken")

        manager(EnabledBootstrapInvitationsConfig(listOf(bootstrapInvitation))).onApplicationEvent(mockk())

        coVerifyOrder {
            invitationManager.revokeInvitation(previous, any())
            invitationManager.createInvitation(any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) {
            invitationManager.revokeInvitation(consumed, any())
            invitationManager.revokeInvitation(fromAdmin, any())
        }
    }

    @Test
    fun `onApplicationEvent - Revokes only its own previous invitation where another key shares its audience`() {
        val secondInvitation = bootstrapInvitation.copy(id = "second-admin")
        val firstPrevious = invitation(createdBy = InvitationActor.Bootstrap("first-admin"))
        val secondPrevious = invitation(createdBy = InvitationActor.Bootstrap("second-admin"))
        coEvery { configReadiness.getConfigurationErrors() } returns emptyList()
        coEvery { consentManager.findActiveConsentsByAudience("default") } returns emptyList()
        coEvery { invitationManager.findByAudienceId("default") } returns listOf(firstPrevious, secondPrevious)
        coEvery {
            invitationManager.revokeInvitation(firstPrevious, InvitationActor.Bootstrap("first-admin"))
        } returns mockk()
        coEvery {
            invitationManager.revokeInvitation(secondPrevious, InvitationActor.Bootstrap("second-admin"))
        } returns mockk()
        coEvery {
            invitationManager.createInvitation(any(), any(), any(), any(), any(), any(), any())
        } returns (mockk<Invitation>() to "rawToken")

        manager(EnabledBootstrapInvitationsConfig(listOf(bootstrapInvitation, secondInvitation)))
            .onApplicationEvent(mockk())

        coVerify(exactly = 0) {
            invitationManager.revokeInvitation(firstPrevious, InvitationActor.Bootstrap("second-admin"))
            invitationManager.revokeInvitation(secondPrevious, InvitationActor.Bootstrap("first-admin"))
        }
    }
}
