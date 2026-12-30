package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.authorization.AuthorizationCodeManager
import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.consent.Consent
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.step.consent.ConsentInteractiveFlowStepManager
import com.sympauthy.business.flow.step.consent.InteractiveFlowSessionStepConsent
import com.sympauthy.business.grant.Grant
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.invitation.Invitation
import com.sympauthy.business.invitation.InvitationManager
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.granting.ScopeGrantingMethodResult
import com.sympauthy.business.scope.granting.UserGrantScopesResult
import com.sympauthy.business.scope.granting.UserScopeGrantingManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.features.EnabledFeaturesConfig
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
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
class OAuth2AuthorizeInteractiveFlowTypeHandlerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var scopeGrantingManager: UserScopeGrantingManager

    @MockK
    lateinit var consentManager: ConsentManager

    @MockK
    lateinit var consentStepManager: ConsentInteractiveFlowStepManager

    @MockK
    lateinit var invitationManager: InvitationManager

    @MockK
    lateinit var authorizationCodeManager: AuthorizationCodeManager

    @MockK
    lateinit var grantManager: GrantManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var passwordManager: PasswordManager

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @MockK
    lateinit var uncheckedFeaturesConfig: EnabledFeaturesConfig

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

    @InjectMockKs
    lateinit var handler: OAuth2AuthorizeInteractiveFlowTypeHandler

    private val testAudience = Audience(
        id = "test-audience",
        tokenAudience = "test-audience",
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )
    private val testClient = mockk<Client> { every { audience } returns testAudience }
    private val testUser = mockk<User>()
    private val testConsent = Consent(
        id = CONSENT_ID,
        userId = UUID.randomUUID(),
        audienceId = testAudience.id,
        clientId = null,
        promptedByClientId = "client-id",
        scopes = emptyList(),
        userConsentedScopes = emptyList(),
        consentedAt = LocalDateTime.now(),
        updatedAt = LocalDateTime.now(),
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    /**
     * Stubs completing the authorization of [session] for [userId] up to its code: the account read, one scope granted,
     * recorded as [oauth2AfterGranted], the consent saved, and the grant opened with its code generated. Returns the
     * grant.
     */
    private fun stubCompletedAuthorization(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        oauth2AfterGranted: InteractiveFlowSessionTypeOAuth2Authorize
    ): Grant {
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery {
            scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
        } returns grantScopesResultOf(grantedScopeObjects)
        coEvery {
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
        } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testClient, any(), any()) } returns testConsent
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null
        coEvery {
            authorizationManager.setConsentedBy(session, oauth2AfterGranted, ConsentedBy.AUTO)
        } returns oauth2AfterGranted
        val grant = mockk<Grant>()
        coEvery {
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id, CONSENT_ID)
        } returns grant
        coEvery { authorizationCodeManager.generateCode(oauth2AfterGranted, grant) } returns mockk()
        return grant
    }

    /** Stubs opening the grant of [userId] for the audience and generating the code of [session] under it. */
    private fun stubCodeIssuance(session: OnGoingInteractiveFlowSession, userId: UUID) {
        val grant = mockk<Grant>()
        coEvery {
            grantManager.createAuthorizationCodeGrant(session, any(), userId, testAudience.id, CONSENT_ID)
        } returns grant
        coEvery { authorizationCodeManager.generateCode(any(), grant) } returns mockk()
    }

    @Test
    fun `handsOffOnce - Hand the authorization code to the request that completed the session only`() {
        assertTrue(handler.handsOffOnce)
    }

    @Test
    fun `prepareTerminalEffect - Decide without writing, then record the authorization when applied`() = runTest {
        val userId = UUID.randomUUID()
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))

        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery {
            scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
        } returns grantScopesResultOf(
            grantedScopeObjects
        )
        coEvery {
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
        } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testClient, any(), any()) } returns testConsent
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null
        coEvery {
            authorizationManager.setConsentedBy(session, oauth2AfterGranted, ConsentedBy.AUTO)
        } returns oauth2AfterGranted
        val grant = mockk<Grant>()
        coEvery {
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id, CONSENT_ID)
        } returns grant
        coEvery { authorizationCodeManager.generateCode(oauth2AfterGranted, grant) } returns mockk()

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))

        // Deciding runs outside the completion transaction, so it writes nothing of its own.
        coVerify(exactly = 0) { authorizationManager.setGrantedScopes(any(), any(), any()) }
        coVerify(exactly = 0) { consentManager.saveConsent(any(), any(), any(), any()) }

        effect.apply()

        coVerifyOrder {
            scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
            consentManager.saveConsent(testUser, testClient, any(), any())
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id, CONSENT_ID)
            authorizationCodeManager.generateCode(oauth2AfterGranted, grant)
        }
    }

    /**
     * Applies the terminal effect of an authorization asking [consentableScopes], whose consent step recorded
     * [acceptedScopes], into a consent that then holds [userConsentedScopes] as the person's, and answers how the
     * grant's scopes are recorded as consented.
     */
    private suspend fun consentedByOf(
        consentableScopes: List<String>,
        acceptedScopes: List<String>?,
        userConsentedScopes: List<String>
    ): ConsentedBy {
        val userId = UUID.randomUUID()
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", consentedScopes = consentableScopes)

        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList()) } returns
            grantScopesResultOf(grantedScopeObjects)
        coEvery {
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
        } returns oauth2AfterGranted
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns acceptedScopes?.let {
            InteractiveFlowSessionStepConsent(sessionId = session.id, scopes = it, acceptedAt = LocalDateTime.now())
        }
        coEvery {
            consentManager.saveConsent(testUser, testClient, consentableScopes, acceptedScopes.orEmpty())
        } returns testConsent.copy(scopes = consentableScopes, userConsentedScopes = userConsentedScopes)
        val consentedBy = slot<ConsentedBy>()
        coEvery {
            authorizationManager.setConsentedBy(session, oauth2AfterGranted, capture(consentedBy))
        } returns oauth2AfterGranted
        stubCodeIssuance(session, userId)

        assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session)).apply()
        return consentedBy.captured
    }

    @Test
    fun `prepareTerminalEffect - Record the scopes consented by the person where they gave every one`() = runTest {
        assertEquals(
            ConsentedBy.USER,
            consentedByOf(listOf("profile", "email"), listOf("email"), listOf("profile", "email"))
        )
    }

    @Test
    fun `prepareTerminalEffect - Record the scopes consented automatically where the person gave not every one`() =
        runTest {
            assertEquals(ConsentedBy.AUTO, consentedByOf(listOf("profile", "email"), null, listOf("email")))
        }

    @Test
    fun `prepareTerminalEffect - Record no consentable scope as consented automatically`() = runTest {
        assertEquals(ConsentedBy.AUTO, consentedByOf(emptyList(), null, emptyList()))
    }

    @Test
    fun `prepareTerminalEffect - Refuse the authorization where the password it proved was replaced since`() =
        runTest {
            val userId = UUID.randomUUID()
            val passwordId = UUID.randomUUID()
            val grantedScopeObjects = listOf(mockk<EnabledScope>())
            val session = createOnGoingSession(userId = userId)
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
                .copy(passwordId = passwordId)

            coEvery { userManager.findById(userId) } returns testUser
            val oauth2 = stubAudienceClaims(session, userId, emptyList())
            coEvery {
                scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
            } returns grantScopesResultOf(
                grantedScopeObjects
            )
            coEvery {
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
        } returns oauth2AfterGranted
            coEvery { passwordManager.isPasswordStored(testUser, passwordId) } returns false

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            val exception = assertThrows<BusinessException> { effect.apply() }

            assertEquals("flow.authorization_flow.complete.password_replaced", exception.detailsId)
            assertFalse(exception.recoverable)
            coVerify(exactly = 0) { consentManager.saveConsent(any(), any(), any(), any()) }
            coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `prepareTerminalEffect - Refuse the authorization where the passkey it proved was removed since`() =
        runTest {
            val userId = UUID.randomUUID()
            val passkeyId = UUID.randomUUID()
            val grantedScopeObjects = listOf(mockk<EnabledScope>())
            val session = createOnGoingSession(userId = userId)
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
                .copy(passkeyId = passkeyId)

            coEvery { userManager.findById(userId) } returns testUser
            val oauth2 = stubAudienceClaims(session, userId, emptyList())
            coEvery {
                scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
            } returns grantScopesResultOf(grantedScopeObjects)
            coEvery {
                authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
            } returns oauth2AfterGranted
            every { testUser.id } returns userId
            coEvery { passkeyManager.isStored(userId, passkeyId) } returns false

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            val exception = assertThrows<BusinessException> { effect.apply() }

            assertEquals("flow.authorization_flow.complete.passkey_removed", exception.detailsId)
            assertFalse(exception.recoverable)
            coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `prepareTerminalEffect - Record the passkey that signed in on the Logon opening the grant`() = runTest {
        val userId = UUID.randomUUID()
        val passkeyId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
            .copy(passkeyId = passkeyId)
        val grant = stubCompletedAuthorization(session, userId, oauth2AfterGranted)
        every { testUser.id } returns userId
        coEvery { passkeyManager.isStored(userId, passkeyId) } returns true

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify {
            auditManager.recordLogon(session.id, userId, "client-id", grant, any(), any(), AuditAuthFactor.WEBAUTHN)
        }
    }

    @Test
    fun `prepareTerminalEffect - Record a Logon proving a second factor where a method was enrolled`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(
            userId = userId,
            steps = listOf(
                InteractiveFlowStep.SIGN_UP,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.TOTP_ENROLLMENT
            ),
            mfaPassedDate = LocalDateTime.now()
        )
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
        val grant = stubCompletedAuthorization(session, userId, oauth2AfterGranted)

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify {
            auditManager.recordLogon(session.id, userId, "client-id", grant, any(), isMfa = true, null)
        }
    }

    @Test
    fun `prepareTerminalEffect - Record a Logon proving no second factor where the enrollment was skipped`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = createOnGoingSession(
                userId = userId,
                steps = listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT),
                mfaPassedDate = LocalDateTime.now()
            )
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
            val grant = stubCompletedAuthorization(session, userId, oauth2AfterGranted)

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            effect.apply()

            coVerify {
                auditManager.recordLogon(session.id, userId, "client-id", grant, any(), isMfa = false, null)
            }
        }

    @Test
    fun `prepareTerminalEffect - Open the grant where the password it proved is still stored`() = runTest {
        val userId = UUID.randomUUID()
        val passwordId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
            .copy(passwordId = passwordId)
        stubCompletedAuthorization(session, userId, oauth2AfterGranted)
        coEvery { passwordManager.isPasswordStored(testUser, passwordId) } returns true

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerifyOrder {
            passwordManager.isPasswordStored(testUser, passwordId)
            grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, testAudience.id, CONSENT_ID)
        }
    }

    @Test
    fun `prepareTerminalEffect - Move the last authentication to when the credential was seen, after the lock`() =
        runTest {
            val userId = UUID.randomUUID()
            val credentialProvenDate = LocalDateTime.of(2026, 11, 5, 10, 0)
            val session = createOnGoingSession(userId = userId)
            // A provider's sign-in, dated by the provider months before this server saw it.
            val oauth2AfterGranted = oauth2Of(clientId = "client-id", grantedScopes = listOf("read"))
                .copy(
                    authenticationDate = credentialProvenDate.minusMonths(3),
                    credentialProvenDate = credentialProvenDate
                )
            stubCompletedAuthorization(session, userId, oauth2AfterGranted)
            coEvery { userManager.markAuthenticated(userId, credentialProvenDate) } just runs

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            coVerify(exactly = 0) { userManager.markAuthenticated(any(), any()) }

            effect.apply()

            coVerifyOrder {
                consentManager.saveConsent(testUser, testClient, any(), any())
                userManager.markAuthenticated(userId, credentialProvenDate)
            }
        }

    @Test
    fun `prepareTerminalEffect - Consume the invitation where the session signed up the account`() = runTest {
        val userId = UUID.randomUUID()
        val invitationId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(
            clientId = "client-id",
            grantedScopes = listOf("read"),
            invitationId = invitationId
        )
        stubCompletedAuthorization(session, userId, oauth2AfterGranted)
        coEvery { authorizationManager.canInvitationReachAccount(session) } returns true
        coJustRun { authorizationManager.checkInvitationEnabled(oauth2AfterGranted) }
        val invitation = mockk<Invitation>()
        coEvery { invitationManager.findById(invitationId) } returns invitation
        coEvery { invitationManager.consumeInvitation(invitation, testUser) } returns mockk()

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify { invitationManager.consumeInvitation(invitation, testUser) }
    }

    @Test
    fun `prepareTerminalEffect - Refuse to consume an invitation its audience no longer enables`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(
            clientId = "client-id",
            grantedScopes = listOf("read"),
            invitationId = UUID.randomUUID()
        )
        val grantedScopeObjects = listOf(mockk<EnabledScope>())
        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery {
            scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList())
        } returns grantScopesResultOf(grantedScopeObjects)
        coEvery {
            authorizationManager.setGrantedScopes(session, grantedScopeObjects, any())
        } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testClient, any(), any()) } returns testConsent
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null
        coEvery {
            authorizationManager.setConsentedBy(session, oauth2AfterGranted, ConsentedBy.AUTO)
        } returns oauth2AfterGranted
        coEvery { authorizationManager.canInvitationReachAccount(session) } returns true
        coEvery {
            authorizationManager.checkInvitationEnabled(oauth2AfterGranted)
        } throws businessExceptionOf("invitation.disabled")

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        val exception = assertThrows<BusinessException> { effect.apply() }

        assertEquals("invitation.disabled", exception.detailsId)
        coVerify(exactly = 0) { invitationManager.consumeInvitation(any(), any()) }
        coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `prepareTerminalEffect - Leave the invitation pending where the session signed in to an existing account`() =
        runTest {
            val userId = UUID.randomUUID()
            val invitationId = UUID.randomUUID()
            val session = createOnGoingSession(userId = userId)
            val oauth2AfterGranted = oauth2Of(
                clientId = "client-id",
                grantedScopes = listOf("read"),
                invitationId = invitationId
            )
            stubCompletedAuthorization(session, userId, oauth2AfterGranted)
            coEvery { authorizationManager.canInvitationReachAccount(session) } returns false

            val effect = assertInstanceOf(
                PreparedTerminalEffect.Apply::class.java,
                handler.prepareTerminalEffect(session)
            )
            effect.apply()

            coVerify(exactly = 0) { invitationManager.consumeInvitation(any(), any()) }
            coVerify { grantManager.createAuthorizationCodeGrant(session, oauth2AfterGranted, userId, any(), any()) }
        }

    @Test
    fun `prepareTerminalEffect - Fail when no scope granted and access without scope is disallowed`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)

        every { uncheckedFeaturesConfig.allowAccessToClientWithoutScope } returns false
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList()) } returns
            grantScopesResultOf(emptyList())

        val result = handler.prepareTerminalEffect(session)

        val fail = assertInstanceOf(PreparedTerminalEffect.Fail::class.java, result)
        assertEquals("flow.authorization_flow.complete.no_scope", fail.error.detailsId)
        coVerify(exactly = 0) { authorizationManager.setGrantedScopes(any(), any(), any()) }
        coVerify(exactly = 0) { grantManager.createAuthorizationCodeGrant(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { authorizationCodeManager.generateCode(any(), any()) }
    }

    @Test
    fun `prepareTerminalEffect - Proceed when no scope granted but access without scope is allowed`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val oauth2AfterGranted = oauth2Of(
            clientId = "client-id",
            grantedScopes = emptyList(),
            consentedScopes = emptyList()
        )

        every { uncheckedFeaturesConfig.allowAccessToClientWithoutScope } returns true
        coEvery { userManager.findById(userId) } returns testUser
        val oauth2 = stubAudienceClaims(session, userId, emptyList())
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList()) } returns
            grantScopesResultOf(emptyList())
        coEvery { authorizationManager.setGrantedScopes(session, emptyList(), any()) } returns oauth2AfterGranted
        coEvery { consentManager.saveConsent(testUser, testClient, any(), any()) } returns testConsent
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null
        coEvery {
            authorizationManager.setConsentedBy(session, oauth2AfterGranted, ConsentedBy.AUTO)
        } returns oauth2AfterGranted

        stubCodeIssuance(session, userId)

        val effect = assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        effect.apply()

        coVerify { authorizationCodeManager.generateCode(oauth2AfterGranted, any()) }
    }

    @Test
    fun `prepareTerminalEffect - Proceed on a consented scope when the granting pipeline granted none`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)

        val oauth2 = stubAudienceClaims(session, userId, emptyList(), consentedScopes = listOf("profile"))
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, testClient, emptyList()) } returns
            grantScopesResultOf(emptyList())

        assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
    }

    @Test
    fun `prepareTerminalEffect - Read the claims of the audience the authorization is for`() = runTest {
        val userId = UUID.randomUUID()
        val session = createOnGoingSession(userId = userId)
        val audienceClaims = listOf(mockk<CollectedClaim>())

        val oauth2 = stubAudienceClaims(session, userId, audienceClaims)
        coEvery { scopeGrantingManager.grantScopes(session, oauth2, testClient, audienceClaims) } returns
            grantScopesResultOf(listOf(mockk<EnabledScope>()))

        assertInstanceOf(PreparedTerminalEffect.Apply::class.java, handler.prepareTerminalEffect(session))
        coVerify { scopeGrantingManager.grantScopes(session, oauth2, testClient, audienceClaims) }
    }

    @Test
    fun `debugInformation - Name the client, the request and the decisions taken on it`() = runTest {
        val session = oauth2SessionMock()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(
            clientId = "web-app",
            requestedScopes = listOf("openid", "profile"),
            consentedScopes = listOf("openid")
        )

        val information = handler.debugInformation(session).associateBy { it.code }

        assertEquals(DebugInformation.Text("client_id", "web-app"), information["client_id"])
        assertEquals("https://example.com/callback", information["redirect_uri"]?.value)
        assertEquals(
            DebugInformation.TextList("requested_scopes", listOf("openid", "profile")),
            information["requested_scopes"]
        )
        assertEquals(listOf("openid"), information["consented_scopes"]?.value)
        assertInstanceOf(LocalDateTime::class.java, information["consented_at"]?.value)
        assertEquals("auto", information["consented_by"]?.value)
    }

    @Test
    fun `debugInformation - Describe a session holding no account from its record`() = runTest {
        val session = createOnGoingSession(userId = null)
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(clientId = "web-app")

        val information = handler.debugInformation(session)

        assertEquals(OAUTH2_CODES, information.map { it.code })
        assertEquals("web-app", information.first { it.code == "client_id" }.value)
    }

    @Test
    fun `debugInformation - Describe a completed authorization from its record`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession>()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(
            clientId = "web-app",
            grantedScopes = listOf("openid")
        )

        val information = handler.debugInformation(session)

        assertEquals(OAUTH2_CODES, information.map { it.code })
        assertEquals(listOf("openid"), information.first { it.code == "granted_scopes" }.value)
    }

    @Test
    fun `debugInformation - Report the state and the nonce as present rather than publishing them`() = runTest {
        val session = oauth2SessionMock()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(
            state = "a-state-only-the-client-holds",
            nonce = "a-nonce-only-the-browser-holds"
        )

        val information = handler.debugInformation(session)
        val emitted = information.mapNotNull { it.value?.toString() }

        assertEquals(DebugInformation.Presence("state", true), information.first { it.code == "state" })
        assertEquals(DebugInformation.Presence("nonce", true), information.first { it.code == "nonce" })
        assertFalse(emitted.any { it.contains("a-state-only-the-client-holds") })
        assertFalse(emitted.any { it.contains("a-nonce-only-the-browser-holds") })
    }

    @Test
    fun `debugInformation - Report an absent state and nonce as absent`() = runTest {
        val session = oauth2SessionMock()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(state = null, nonce = null)

        val information = handler.debugInformation(session)

        assertEquals(false, information.first { it.code == "state" }.value)
        assertEquals(false, information.first { it.code == "nonce" }.value)
    }

    @Test
    fun `debugInformation - Report the code challenge as present, beside its method`() = runTest {
        val session = oauth2SessionMock()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(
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
    fun `debugInformation - Report no method where the request carried no code challenge`() = runTest {
        val session = oauth2SessionMock()
        coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns oauth2Of(codeChallenge = null)

        val information = handler.debugInformation(session)

        assertEquals(false, information.first { it.code == "code_challenge" }.value)
        assertNull(information.first { it.code == "code_challenge_method" }.value)
    }

    @Test
    fun `debugInformation - Emit every code with no value when the session carries no OAuth2 record`() =
        runTest {
            val session = oauth2SessionMock()
            coEvery { authorizationManager.fetchReadableOAuth2OrNull(session) } returns null

            val information = handler.debugInformation(session)

            assertEquals(OAUTH2_CODES, information.map { it.code })
            assertTrue(information.all { it.value == null })
        }

    /**
     * The record the client and its audience are resolved from before anything is granted, and the read made
     * with it. Nothing stubs `findByUserId`, so a handler reading the claims unnarrowed reaches no stub at all.
     */
    private fun stubAudienceClaims(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        audienceClaims: List<CollectedClaim>,
        consentedScopes: List<String>? = null,
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val oauth2 = oauth2Of(clientId = "client-id", consentedScopes = consentedScopes)
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationManager.getClient(oauth2) } returns testClient
        coEvery { collectedClaimManager.findByUserIdAndAudience(userId, testAudience.id) } returns audienceClaims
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
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        return InteractiveFlowSessionTypeOAuth2Authorize(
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

    private fun oauth2SessionMock() = mockk<OnGoingInteractiveFlowSession>()

    private fun createOnGoingSession(
        userId: UUID?,
        steps: List<InteractiveFlowStep> = listOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.CLAIMS,
            InteractiveFlowStep.CLAIMS_VALIDATION
        ),
        mfaPassedDate: LocalDateTime? = null,
    ): OnGoingInteractiveFlowSession {
        return OnGoingInteractiveFlowSession(
            id = UUID.randomUUID(),
            steps = steps,
            flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
            initiatingClientId = null,
            uiLocales = emptyList(),
            flowId = "flow-id",
            expirationDate = LocalDateTime.now().plusHours(1),
            startedBy = null,
            passkeyUsable = null,
            handBack = null,
            sessionDate = LocalDateTime.now(),
            userId = userId,
            mfaPassedDate = mfaPassedDate
        )
    }

    private companion object {
        val CONSENT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000901")
        val OAUTH2_CODES = listOf(
            "client_id", "redirect_uri", "requested_scopes", "consented_scopes", "consented_at", "consented_by",
            "granted_scopes", "granted_at", "granted_by", "invitation_id", "state", "nonce", "code_challenge",
            "code_challenge_method"
        )
    }
}
