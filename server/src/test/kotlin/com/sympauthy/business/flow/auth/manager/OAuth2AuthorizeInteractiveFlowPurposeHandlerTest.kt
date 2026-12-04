package com.sympauthy.business.flow.auth.manager

import com.sympauthy.business.audience.model.Audience
import com.sympauthy.business.authorization.manager.AuthorizationCodeManager
import com.sympauthy.business.authorization.model.CodeChallengeMethod
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareClaimManager
import com.sympauthy.business.claim.manager.ConsentAwareCollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaim
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.consent.manager.ConsentManager
import com.sympauthy.business.consent.model.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.auth.model.OAuth2AuthorizeInteractiveFlowStatus
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowSessionOAuth2
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import com.sympauthy.business.flow.model.PurposeDebugInformation
import com.sympauthy.business.flow.oauth2.manager.InteractiveFlowSessionOAuth2Manager
import com.sympauthy.business.grant.manager.GrantManager
import com.sympauthy.business.grant.model.Grant
import com.sympauthy.business.invitation.manager.InvitationManager
import com.sympauthy.business.invitation.model.Invitation
import com.sympauthy.business.invitation.model.ProposedClaim
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.password.manager.PasswordManager
import com.sympauthy.business.scope.granting.manager.UserGrantScopesResult
import com.sympauthy.business.scope.granting.manager.UserScopeGrantingManager
import com.sympauthy.business.scope.granting.model.ScopeGrantingMethodResult
import com.sympauthy.business.scope.model.EnabledScope
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.business.validationcode.model.ValidationCodeReason
import com.sympauthy.config.model.EnabledFeaturesConfig
import com.sympauthy.config.model.EnabledMfaConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import jakarta.inject.Provider
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class OAuth2AuthorizeInteractiveFlowPurposeHandlerTest {

    @MockK
    lateinit var oauth2Manager: InteractiveFlowSessionOAuth2Manager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var consentAwareClaimManager: ConsentAwareClaimManager

    @MockK
    lateinit var consentAwareCollectedClaimManager: ConsentAwareCollectedClaimManager

    @MockK
    lateinit var interactiveAuthFlowSessionManager: InteractiveAuthFlowSessionManager

    @MockK
    lateinit var claimValidationManager: InteractiveAuthFlowSessionClaimValidationManager

    @MockK
    lateinit var scopeGrantingManager: UserScopeGrantingManager

    @MockK
    lateinit var consentManager: ConsentManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var authorizationCodeManager: AuthorizationCodeManager

    @MockK
    lateinit var grantManager: GrantManager

    @MockK
    lateinit var uncheckedMfaConfig: EnabledMfaConfig

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var uncheckedFeaturesConfig: EnabledFeaturesConfig

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var passwordManager: PasswordManager

    private val testAudience = Audience(id = "test-audience", tokenAudience = "test-audience")

    private val testClient = Client(
        id = "test-client",
        secret = null,
        audience = testAudience,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null
    )
    private val testUser = mockk<User>()
    private val clientManagerProvider: Provider<ClientManager> = Provider { clientManager }

    @SpyK
    @InjectMockKs
    lateinit var handler: OAuth2AuthorizeInteractiveFlowPurposeHandler

    /** Stubs opening the grant of [userId] for the audience and generating the code of [session] under it. */
    private fun stubCodeIssuance(session: OnGoingInteractiveFlowSession, userId: UUID) {
        val grant = mockk<Grant>()
        coEvery { grantManager.createAuthorizationCodeGrant(session, any(), userId, testAudience.id) } returns grant
        coEvery { authorizationCodeManager.generateCode(any(), grant) } returns mockk()
    }

    @Test
    fun `nextStepOrNull - Missing user without invitation returns SignIn`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of(invitationId = null)
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus(
            missingUser = true
        )

        assertEquals(InteractiveFlowStep.SignIn, handler.nextStepOrNull(session))
    }

    @Test
    fun `nextStepOrNull - Missing user with invitation returns SignUp`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of(invitationId = UUID.randomUUID())
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus(
            missingUser = true
        )

        assertEquals(InteractiveFlowStep.SignUp, handler.nextStepOrNull(session))
    }

    @Test
    fun `nextStepOrNull - Missing required claims returns CollectClaims`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of()
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus(
            missingRequiredClaims = true
        )

        assertEquals(InteractiveFlowStep.CollectClaims, handler.nextStepOrNull(session))
    }

    @Test
    fun `nextStepOrNull - Awaited proposed claims return CollectClaims`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of()
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus(
            awaitingProposedClaims = true
        )

        assertEquals(InteractiveFlowStep.CollectClaims, handler.nextStepOrNull(session))
    }

    @Test
    fun `nextStepOrNull - Missing validation media returns ValidateClaims with the first media`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of()
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus(
            missingMediaForClaimValidation = listOf(ValidationCodeMedia.EMAIL)
        )

        assertEquals(
            InteractiveFlowStep.ValidateClaims(ValidationCodeMedia.EMAIL),
            handler.nextStepOrNull(session)
        )
    }

    @Test
    fun `nextStepOrNull - Returns null once every own step is satisfied`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2Of()
        coEvery { handler.computeStatus(session, any()) } returns OAuth2AuthorizeInteractiveFlowStatus()

        assertNull(handler.nextStepOrNull(session))
    }

    @Test
    fun `followUpPurposes - Returns the required MFA purpose when none is present`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { purposes } returns listOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        }
        coEvery { handler.requiredMfaPurpose(session) } returns InteractiveFlowPurpose.MFA_CHALLENGE

        assertEquals(listOf(InteractiveFlowPurpose.MFA_CHALLENGE), handler.followUpPurposes(session))
    }

    @Test
    fun `followUpPurposes - Empty when no MFA purpose is required`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { purposes } returns listOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        }
        coEvery { handler.requiredMfaPurpose(session) } returns null

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }

    @Test
    fun `followUpPurposes - Empty when an MFA purpose is already present`() = runTest {
        // requiredMfaPurpose is left unstubbed: reaching the assertion proves the handler never consulted it
        // because an MFA purpose is already in the list.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { purposes } returns listOf(
                InteractiveFlowPurpose.OAUTH2_AUTHORIZE,
                InteractiveFlowPurpose.MFA_CHALLENGE
            )
        }

        assertTrue(handler.followUpPurposes(session).isEmpty())
    }

    @Test
    fun `requiredMfaPurpose - Returns null when MFA is disabled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        every { uncheckedMfaConfig.enabled } returns false

        assertNull(handler.requiredMfaPurpose(session))
    }

    @Test
    fun `requiredMfaPurpose - Returns MFA_CHALLENGE when the user is enrolled`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> { every { this@mockk.userId } returns userId }
        every { uncheckedMfaConfig.enabled } returns true
        coEvery { sessionManager.getUser(session) } returns testUser
        coEvery { totpManager.isEnrolled(testUser) } returns true

        assertEquals(InteractiveFlowPurpose.MFA_CHALLENGE, handler.requiredMfaPurpose(session))
    }

    @Test
    fun `requiredMfaPurpose - Returns MFA_ENROLLMENT on sign-up when not enrolled`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { signedUp } returns true
        }
        every { uncheckedMfaConfig.enabled } returns true
        coEvery { sessionManager.getUser(session) } returns testUser
        coEvery { totpManager.isEnrolled(testUser) } returns false

        assertEquals(InteractiveFlowPurpose.MFA_ENROLLMENT, handler.requiredMfaPurpose(session))
    }

    @Test
    fun `requiredMfaPurpose - Returns MFA_ENROLLMENT on sign-in when required and not enrolled`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { signedUp } returns false
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.required } returns true
        coEvery { sessionManager.getUser(session) } returns testUser
        coEvery { totpManager.isEnrolled(testUser) } returns false

        assertEquals(InteractiveFlowPurpose.MFA_ENROLLMENT, handler.requiredMfaPurpose(session))
    }

    @Test
    fun `requiredMfaPurpose - Returns null on sign-in when not enrolled and not required`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { this@mockk.userId } returns userId
            every { signedUp } returns false
        }
        every { uncheckedMfaConfig.enabled } returns true
        every { uncheckedMfaConfig.required } returns false
        coEvery { sessionManager.getUser(session) } returns testUser
        coEvery { totpManager.isEnrolled(testUser) } returns false

        assertNull(handler.requiredMfaPurpose(session))
    }

    @Test
    fun `prepareTerminalEffect - Decides without writing, then records the authorization when applied`() = runTest {
        val userId = UUID.randomUUID()
        val clientId = "client-id"
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = clientId, grantedScopes = listOf("read"))

        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns grantScopesResultOf(
            grantedScopeObjects
        )
        coEvery { oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any()) } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testAudience, "client-id", any()) } returns mockk()
        val grant = mockk<Grant>()
        coEvery {
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id)
        } returns grant
        coEvery { authorizationCodeManager.generateCode(oauth2AfterGranted, grant) } returns mockk()

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))

        // Deciding runs outside the completion transaction, so it writes nothing of its own.
        coVerify(exactly = 0) { oauth2Manager.setGrantedScopes(any(), any(), any()) }
        coVerify(exactly = 0) { consentManager.saveConsent(any(), any(), any(), any()) }

        effect.apply()

        coVerifyOrder {
            scopeGrantingManager.grantScopes(session, oauth2, emptyList())
            oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any())
            consentManager.saveConsent(testUser, testAudience, "client-id", any())
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id)
            authorizationCodeManager.generateCode(oauth2AfterGranted, grant)
        }
    }

    @Test
    fun `prepareTerminalEffect - Refuses the authorization where the password it proved was replaced since`() =
        runTest {
            val userId = UUID.randomUUID()
            val passwordId = UUID.randomUUID()
            val grantedScopeObjects = listOf(mockk<EnabledScope>())
            val session = createOnGoingSession(userId = userId)
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
                .copy(passwordId = passwordId)

            coEvery { userManager.findById(userId) } returns testUser
            val oauth2 = stubAudienceClaims(session, userId, emptyList())
            coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns grantScopesResultOf(
                grantedScopeObjects
            )
            coEvery { oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any()) } returns oauth2AfterGranted
            coEvery { passwordManager.isPasswordStored(testUser, passwordId) } returns false

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            val exception = assertThrows<BusinessException> { effect.apply() }

            assertEquals("flow.authorization_flow.complete.password_replaced", exception.detailsId)
            assertFalse(exception.recoverable)
            coVerify(exactly = 0) { consentManager.saveConsent(any(), any(), any(), any()) }
            coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any()) }
        }

    @Test
    fun `prepareTerminalEffect - Opens the grant where the password it proved is still stored`() = runTest {
        val userId = UUID.randomUUID()
        val passwordId = UUID.randomUUID()
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
            .copy(passwordId = passwordId)

        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns grantScopesResultOf(
            grantedScopeObjects
        )
        coEvery { oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any()) } returns oauth2AfterGranted
        coEvery { passwordManager.isPasswordStored(testUser, passwordId) } returns true
        coEvery { consentManager.saveConsent(testUser, testAudience, "client-id", any()) } returns mockk()
        val grant = mockk<Grant>()
        coEvery {
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id)
        } returns grant
        coEvery { authorizationCodeManager.generateCode(oauth2AfterGranted, grant) } returns mockk()

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerifyOrder {
            passwordManager.isPasswordStored(testUser, passwordId)
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id)
        }
    }

    @Test
    fun `prepareTerminalEffect - Moves the last authentication to the date the grant states, after the lock`() =
        runTest {
            val userId = UUID.randomUUID()
            val authenticationDate = LocalDateTime.of(2026, 11, 5, 10, 0)
            val grantedScopeObjects = listOf(mockk<EnabledScope>())
            val session = createOnGoingSession(userId = userId)
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
                .copy(authenticationDate = authenticationDate)

            coEvery { userManager.findById(userId) } returns testUser
            val oauth2 = stubAudienceClaims(session, userId, emptyList())
            coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns grantScopesResultOf(
                grantedScopeObjects
            )
            coEvery { oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any()) } returns oauth2AfterGranted
            coEvery { consentManager.saveConsent(testUser, testAudience, "client-id", any()) } returns mockk()
            val grant = mockk<Grant>()
            coEvery {
                grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id)
            } returns grant
            coEvery { authorizationCodeManager.generateCode(oauth2AfterGranted, grant) } returns mockk()
            coEvery { userManager.markAuthenticated(userId, authenticationDate) } just runs

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            coVerify(exactly = 0) { userManager.markAuthenticated(any(), any()) }

            effect.apply()

            coVerifyOrder {
                consentManager.saveConsent(testUser, testAudience, "client-id", any())
                userManager.markAuthenticated(userId, authenticationDate)
            }
        }

    @Test
    fun `prepareTerminalEffect - Consumes the invitation that brought the end-user here`() = runTest {
        val userId = UUID.randomUUID()
        val clientId = "client-id"
        val invitationId = UUID.randomUUID()
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(
            clientId = clientId,
            grantedScopes = listOf("read"),
            invitationId = invitationId
        )

        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns grantScopesResultOf(
            grantedScopeObjects
        )
        coEvery { oauth2Manager.setGrantedScopes(session, grantedScopeObjects, any()) } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testAudience, "client-id", any()) } returns mockk()
        val invitation = mockk<Invitation>()
        coEvery { invitationManager.findById(invitationId) } returns invitation
        coEvery { invitationManager.consumeInvitation(invitation, testUser) } returns mockk()

        stubCodeIssuance(session, userId)

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify { invitationManager.consumeInvitation(invitation, testUser) }
    }

    @Test
    fun `prepareTerminalEffect - Fails when no scope granted and access without scope is disallowed`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)

        every { uncheckedFeaturesConfig.allowAccessToClientWithoutScope } returns false
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns
                grantScopesResultOf(emptyList())

        val result = handler.prepareTerminalEffect(session)

        val fail = assertInstanceOf(PreparedTerminalEffect.Fail::class.java, result)
        assertEquals("flow.authorization_flow.complete.no_scope", fail.error.detailsId)
        coVerify(exactly = 0) { oauth2Manager.setGrantedScopes(any(), any(), any()) }
        coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any()) }
        coVerify(exactly = 0) { authorizationCodeManager.generateCode(any(), any()) }
    }

    @Test
    fun `prepareTerminalEffect - Proceeds when no scope granted but access without scope is allowed`() = runTest {
        val userId = UUID.randomUUID()
        val clientId = "client-id"
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(
            clientId = clientId,
            grantedScopes = emptyList(),
            consentedScopes = emptyList()
        )

        every { uncheckedFeaturesConfig.allowAccessToClientWithoutScope } returns true
        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns
                grantScopesResultOf(emptyList())
        coEvery { oauth2Manager.setGrantedScopes(session, emptyList(), any()) } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, any(), "client-id", any()) } returns mockk()

        stubCodeIssuance(session, userId)

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify { authorizationCodeManager.generateCode(oauth2AfterGranted, any()) }
    }

    @Test
    fun `prepareTerminalEffect - Proceeds on a consented scope when the granting pipeline granted none`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)

        val oauth2 = stubAudienceClaims(session, userId, emptyList(), consentedScopes = listOf("profile"))
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, emptyList()) } returns
                grantScopesResultOf(emptyList())

        assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `prepareTerminalEffect - Read the claims of the audience the authorization is for`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val audienceClaims = listOf(mockk<CollectedClaim>())

        val oauth2 = stubAudienceClaims(session, userId, audienceClaims)
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, audienceClaims) } returns
                grantScopesResultOf(listOf(mockk<EnabledScope>()))

        assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        coVerify { scopeGrantingManager.grantScopes(session, oauth2, audienceClaims) }
    }

    @Test
    fun `computeStatus - Missing required claims when not all are collected`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSessionMock(userId)
        val oauth2 = stubClaims(session, userId, allRequiredCollected = false)

        assertTrue(handler.computeStatus(session, oauth2).missingRequiredClaims)
    }

    @Test
    fun `computeStatus - Draw the required set and the validation reasons from the flow's own read`() =
        runTest {
            // The client's half of the ACL is left unstubbed, and both stubs below match on the exact list
            // the flow's read answered: reaching the assertions proves that list reached both, and that the
            // read which would have dropped a claim disclosed to no client was never made.
            val userId = UUID.randomUUID()
            val session = onGoingSessionMock(userId)
            val consentedScopes = listOf("openid", "profile")
            val oauth2 = oauth2Of(consentedScopes = consentedScopes)
            val collectedInFlow = listOf(mockk<CollectedClaim>())

            coEvery { oauth2Manager.getClient(oauth2) } returns testClient
            coEvery {
                consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
                    userId, testClient, consentedScopes
                )
            } returns collectedInFlow
            every {
                consentAwareCollectedClaimManager.areAllIdentifierAndRequiredClaimsCollectedInFlow(
                    collectedInFlow, testClient, consentedScopes
                )
            } returns true
            every {
                claimValidationManager.getReasonsToSendValidationCode(testAudience, collectedInFlow)
            } returns emptyList()
            every {
                consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(testClient, consentedScopes)
            } returns emptyList()
            coEvery { interactiveAuthFlowSessionManager.listProposedClaims(session, emptyList()) } returns emptyList()

            val status = handler.computeStatus(session, oauth2)

            assertFalse(status.missingRequiredClaims)
            assertTrue(status.missingMediaForClaimValidation.isEmpty())
        }

    @Test
    fun `computeStatus - Missing validation media when a claim needs validation`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSessionMock(userId)
        val oauth2 = stubClaims(
            session, userId, allRequiredCollected = true,
            reasons = listOf(ValidationCodeReason.EMAIL_CLAIM)
        )

        assertTrue(handler.computeStatus(session, oauth2).missingMediaForClaimValidation.isNotEmpty())
    }

    @Test
    fun `computeStatus - Await a proposed claim the end-user has not answered`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSessionMock(userId)
        val givenName = claimOf("given_name")
        val oauth2 = stubClaims(
            session, userId, allRequiredCollected = true,
            collectableClaims = listOf(givenName),
            proposedClaims = listOf(ProposedClaim(claim = givenName, value = "Jane"))
        )

        assertTrue(handler.computeStatus(session, oauth2).awaitingProposedClaims)
    }

    @Test
    fun `computeStatus - Stop awaiting a proposed claim once the end-user answered it without a value`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = onGoingSessionMock(userId)
            val givenName = claimOf("given_name")
            val oauth2 = stubClaims(
                session, userId, allRequiredCollected = true,
                collectedClaims = listOf(mockk { every { claim } returns givenName; every { value } returns null }),
                collectableClaims = listOf(givenName),
                proposedClaims = listOf(ProposedClaim(claim = givenName, value = "Jane"))
            )

            assertFalse(handler.computeStatus(session, oauth2).awaitingProposedClaims)
        }


    @Test
    fun `debugInformation - Names the client, the request and the decisions taken on it`() = runTest {
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns oauth2Of(
            clientId = "web-app",
            requestedScopes = listOf("openid", "profile"),
            consentedScopes = listOf("openid")
        )

        val information = handler.debugInformation(session).associateBy { it.code }

        assertEquals(PurposeDebugInformation.Text("client_id", "web-app"), information["client_id"])
        assertEquals("https://example.com/callback", information["redirect_uri"]?.value)
        assertEquals(
            PurposeDebugInformation.TextList("requested_scopes", listOf("openid", "profile")),
            information["requested_scopes"]
        )
        assertEquals(listOf("openid"), information["consented_scopes"]?.value)
        assertInstanceOf(LocalDateTime::class.java, information["consented_at"]?.value)
        assertEquals("auto", information["consented_by"]?.value)
    }

    @Test
    fun `debugInformation - Reports the state and the nonce as present rather than publishing them`() = runTest {
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns oauth2Of(
            state = "a-state-only-the-client-holds",
            nonce = "a-nonce-only-the-browser-holds"
        )

        val information = handler.debugInformation(session)
        val emitted = information.mapNotNull { it.value?.toString() }

        assertEquals(PurposeDebugInformation.Presence("state", true), information.first { it.code == "state" })
        assertEquals(PurposeDebugInformation.Presence("nonce", true), information.first { it.code == "nonce" })
        assertFalse(emitted.any { it.contains("a-state-only-the-client-holds") })
        assertFalse(emitted.any { it.contains("a-nonce-only-the-browser-holds") })
    }

    @Test
    fun `debugInformation - Reports an absent state and nonce as absent`() = runTest {
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns oauth2Of(state = null, nonce = null)

        val information = handler.debugInformation(session)

        assertEquals(false, information.first { it.code == "state" }.value)
        assertEquals(false, information.first { it.code == "nonce" }.value)
    }

    @Test
    fun `debugInformation - Reports the code challenge as present, beside its method`() = runTest {
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns oauth2Of(
            codeChallenge = "a-challenge-nobody-needs-to-read",
            codeChallengeMethod = CodeChallengeMethod.S256
        )

        val information = handler.debugInformation(session)

        assertEquals(true, information.first { it.code == "code_challenge" }.value)
        assertEquals("S256", information.first { it.code == "code_challenge_method" }.value)
        assertFalse(
            information.mapNotNull { it.value?.toString() }.any { it.contains("a-challenge-nobody-needs-to-read") }
        )
    }

    @Test
    fun `debugInformation - Reports no method where the request carried no code challenge`() = runTest {
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns oauth2Of(codeChallenge = null)

        val information = handler.debugInformation(session)

        assertEquals(false, information.first { it.code == "code_challenge" }.value)
        assertNull(information.first { it.code == "code_challenge_method" }.value)
    }

    @Test
    fun `debugInformation - Emits every code with no value when the session carries no OAuth2 record`() =
        runTest {
            val session = oauth2SessionMock()
            coEvery { oauth2Manager.fetchOAuth2OrNull(session) } returns null

            val information = handler.debugInformation(session)

            assertEquals(OAUTH2_CODES, information.map { it.code })
            assertTrue(information.all { it.value == null })
        }

    @Test
    fun `debugInformation - Answers for a request that failed validation and never knew its client`() = runTest {
        // The row is written so the session can carry its error, with no client and no redirect URI; the
        // model admits neither as null, so reading it back is an internal failure rather than an absence.
        val session = oauth2SessionMock()
        coEvery { oauth2Manager.fetchOAuth2OrNull(session) } throws internalBusinessExceptionOf(
            "mapper.interactive_flow_session_oauth2.invalid_property",
            "property" to "clientId"
        )

        val information = handler.debugInformation(session)

        assertEquals(OAUTH2_CODES, information.map { it.code })
        assertTrue(information.all { it.value == null })
    }

    @Test
    fun `debugInformation - Answers without reading the record when the session was started by another purpose`() =
        runTest {
            // oauth2Manager is left unstubbed: reaching the assertion proves the read the fetch would have
            // refused was never made.
            val session = mockk<FailedInteractiveFlowSession> {
                every { initiatingPurpose } returns InteractiveFlowPurpose.MFA_ENROLLMENT
            }

            val information = handler.debugInformation(session)

            assertEquals(OAUTH2_CODES, information.map { it.code })
            assertTrue(information.all { it.value == null })
        }


    /**
     * The record the audience is resolved from before anything is granted, and the read made with it. Nothing
     * stubs `findByUserId`, so a handler reading the claims unnarrowed reaches no stub at all.
     */
    private fun stubAudienceClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        audienceClaims: List<CollectedClaim>,
        consentedScopes: List<String>? = null,
    ): InteractiveFlowSessionOAuth2 {
        val oauth2 = oauth2Of(clientId = "client-id", consentedScopes = consentedScopes)
        coEvery { oauth2Manager.fetchOAuth2(session) } returns oauth2
        coEvery { oauth2Manager.getAudience(oauth2) } returns testAudience
        coEvery { collectedClaimManager.findByUserIdAndAudience(userId, testAudience.id) } returns audienceClaims
        return oauth2
    }

    private fun claimOf(id: String) = mockk<EnabledClaim> {
        every { this@mockk.id } returns id
    }

    private fun onGoingSessionMock(userId: UUID) = mockk<OnGoingInteractiveFlowSession> {
        every { this@mockk.userId } returns userId
    }

    private fun stubClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        allRequiredCollected: Boolean,
        reasons: List<ValidationCodeReason> = emptyList(),
        collectedClaims: List<CollectedClaim> = emptyList(),
        collectableClaims: List<EnabledClaim> = emptyList(),
        proposedClaims: List<ProposedClaim> = emptyList()
    ): InteractiveFlowSessionOAuth2 {
        val consentedScopes = listOf("openid", "profile")
        val oauth2 = oauth2Of(consentedScopes = consentedScopes)
        coEvery { oauth2Manager.getClient(oauth2) } returns testClient
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(
                userId, testClient, consentedScopes
            )
        } returns collectedClaims
        every {
            consentAwareClaimManager.listClaimsCollectedInFlowWithScopes(testClient, consentedScopes)
        } returns collectableClaims
        coEvery {
            interactiveAuthFlowSessionManager.listProposedClaims(session, collectableClaims)
        } returns proposedClaims
        every {
            consentAwareCollectedClaimManager.areAllIdentifierAndRequiredClaimsCollectedInFlow(
                any(), testClient, consentedScopes
            )
        } returns allRequiredCollected
        every { claimValidationManager.getReasonsToSendValidationCode(any(), any()) } returns reasons
        return oauth2
    }

    private fun oauth2Of(
        clientId: String = "client-id",
        consentedScopes: List<String>? = null,
        grantedScopes: List<String>? = null,
        invitationId: UUID? = null,
        requestedScopes: List<String> = emptyList(),
        state: String? = "state",
        nonce: String? = "nonce",
        codeChallenge: String? = null,
        codeChallengeMethod: CodeChallengeMethod? = null,
    ): InteractiveFlowSessionOAuth2 {
        return InteractiveFlowSessionOAuth2(
            sessionId = UUID.randomUUID(),
            clientId = clientId,
            redirectUri = "https://example.com/callback",
            requestedScopes = requestedScopes,
            state = state,
            nonce = nonce,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            consentedScopes = consentedScopes,
            consentedAt = consentedScopes?.let { LocalDateTime.now() },
            consentedBy = consentedScopes?.let { ConsentedBy.AUTO },
            grantedScopes = grantedScopes,
            invitationId = invitationId,
        )
    }

    private fun grantScopesResultOf(grantedScopes: List<EnabledScope>): UserGrantScopesResult {
        return UserGrantScopesResult(
            requestedScopes = grantedScopes,
            results = listOf(
                ScopeGrantingMethodResult(
                    grantedScopes = grantedScopes,
                    declinedScopes = emptyList()
                )
            )
        )
    }

    private fun oauth2SessionMock() = mockk<OnGoingInteractiveFlowSession> {
        every { initiatingPurpose } returns InteractiveFlowPurpose.OAUTH2_AUTHORIZE
    }

    private fun createOnGoingSession(userId: UUID?): OnGoingInteractiveFlowSession {
        return OnGoingInteractiveFlowSession(
            id = UUID.randomUUID(),
            purposes = listOf(InteractiveFlowPurpose.OAUTH2_AUTHORIZE),
            initiatingPurpose = InteractiveFlowPurpose.OAUTH2_AUTHORIZE,
            initiatingClientId = null,
            uiLocales = emptyList(),
            flowId = "flow-id",
            expirationDate = LocalDateTime.now().plusHours(1),
            startedBy = null,
            handBack = null,
            sessionDate = LocalDateTime.now(),
            userId = userId
        )
    }

    companion object {
        private val OAUTH2_CODES = listOf(
            "client_id", "redirect_uri", "requested_scopes", "consented_scopes", "consented_at", "consented_by",
            "granted_scopes", "granted_at", "granted_by", "invitation_id", "state", "nonce", "code_challenge",
            "code_challenge_method"
        )
    }
}
