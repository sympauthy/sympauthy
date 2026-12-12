package com.sympauthy.api.admin.user

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.collectionRequest
import com.sympauthy.api.defaultPaginationUtil
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.noCapabilities
import com.sympauthy.business.audit.AuditCause
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientRedirectUriManager
import com.sympauthy.business.collection.MfaEnrollmentCollectionManager
import com.sympauthy.business.collection.MfaEnrollmentCollectionManager.EnrolledMfaMethod
import com.sympauthy.business.collection.Page
import com.sympauthy.business.collection.PageParams
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowStepResult
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.mfaenrollment.MfaEnrollmentInteractiveFlowTypeManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.mfa.Passkey
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpEnrollment
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.token.AuthenticationToken
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.mfa.DisabledMfaConfig
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.security.UserAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class AdminUserMfaControllerTest {

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var totpManager: TotpManager

    @MockK
    lateinit var passkeyManager: PasskeyManager

    @MockK
    lateinit var mfaMapper: AdminUserMfaMethodResourceMapper

    @MockK
    lateinit var authorizationFlowManager: AuthorizationFlowManager

    @MockK
    lateinit var clientRedirectUriManager: ClientRedirectUriManager

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var mfaEnrollmentCollectionManager: MfaEnrollmentCollectionManager

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @MockK
    lateinit var mfaEnrollmentManager: MfaEnrollmentInteractiveFlowTypeManager

    @MockK
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK(relaxed = true)
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private fun controller(
        mfaConfig: MfaConfig = EnabledMfaConfig(totp = true, passkey = null, required = false)
    ) = AdminUserMfaController(
        userManager = userManager,
        totpManager = totpManager,
        passkeyManager = passkeyManager,
        mfaEnrollmentCollectionManager = mfaEnrollmentCollectionManager,
        mfaMapper = mfaMapper,
        capabilitiesMapper = capabilitiesMapper,
        authorizationFlowManager = authorizationFlowManager,
        clientRedirectUriManager = clientRedirectUriManager,
        clientManager = clientManager,
        mfaEnrollmentManager = mfaEnrollmentManager,
        engine = engine,
        pageUriMapper = pageUriMapper,
        interactiveAuthFlowSessionControllerUtil = interactiveAuthFlowSessionControllerUtil,
        uncheckedMfaConfig = mfaConfig,
        paginationUtil = defaultPaginationUtil(),
    )

    private val observed = observedRequestOf()
    private val userId: UUID = UUID.randomUUID()
    private val user = mockk<User>()
    private val mfaId: UUID = UUID.randomUUID()
    private val adminId: UUID = UUID.randomUUID()
    private val confirmedDate: LocalDateTime = LocalDateTime.of(2026, 2, 10, 8, 45, 0)

    private fun authenticationOf(userId: UUID): UserAuthentication = mockk {
        every { authenticationToken } returns mockk<AuthenticationToken> {
            every { grant } returns mockk { every { this@mockk.userId } returns userId }
        }
    }

    private fun mockMethod(): EnrolledMfaMethod = EnrolledMfaMethod(
        id = mfaId,
        type = MfaMethodType.TOTP,
        creationDate = confirmedDate,
        confirmedDate = confirmedDate
    )

    private fun mockPasskey(passkeyUserId: UUID = userId): Passkey = Passkey(
        id = mfaId,
        userId = passkeyUserId,
        credentialId = ByteArray(16),
        attestedCredentialData = ByteArray(64),
        attachment = null,
        creationDate = confirmedDate
    )

    private fun mockEnrollment(
        id: UUID = mfaId,
        enrollmentUserId: UUID = userId,
        confirmedDate: LocalDateTime = this.confirmedDate
    ): TotpEnrollment = TotpEnrollment(
        id = id,
        userId = enrollmentUserId,
        secret = ByteArray(20),
        creationDate = confirmedDate,
        confirmedDate = confirmedDate
    )

    private fun mockResource(id: UUID = mfaId): AdminUserMfaMethodResource = AdminUserMfaMethodResource(
        mfaId = id,
        type = "totp",
        registeredAt = confirmedDate
    )

    @Test
    fun `listMfaMethods - Map every enrollment the page holds, and publish the page it came in`() = runTest {
        val enrollment = mockMethod()
        val resource = mockResource()
        coEvery { mfaEnrollmentCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery {
            mfaEnrollmentCollectionManager.listConfirmedEnrollments(user, any(), PageParams(0, 20))
        } returns Page(items = listOf(enrollment), page = 3, size = 7, total = 42)
        every { mfaMapper.toResource(enrollment) } returns resource

        val result = controller().listMfaMethods(collectionRequest(), userId, null, null, null)

        assertEquals(mfaId, result.mfaMethods.single().mfaId)
        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }

    @Test
    fun `listMfaMethods - Returns 404 when user not found`() = runTest {
        coEvery { mfaEnrollmentCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller().listMfaMethods(collectionRequest(), userId, null, null, null)
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `listMfaMethods - Returns empty list when user has no MFA`() = runTest {
        coEvery { mfaEnrollmentCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery {
            mfaEnrollmentCollectionManager.listConfirmedEnrollments(user, any(), PageParams(0, 20))
        } returns Page(items = emptyList(), page = 0, size = 20, total = 0)

        val result = controller().listMfaMethods(collectionRequest(), userId, null, null, null)

        assertTrue(result.mfaMethods.isEmpty())
        assertEquals(0, result.total)
    }

    @Test
    fun `revokeMfaMethod - Deletes the enrollment`() = runTest {
        val enrollment = mockEnrollment()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { totpManager.findConfirmedEnrollmentOrNull(mfaId) } returns enrollment
        coEvery { totpManager.deleteEnrollment(enrollment, AuditCause.Administrator(adminId)) } returns Unit

        controller().revokeMfaMethod(userId, mfaId, authenticationOf(adminId))

        coVerify { totpManager.deleteEnrollment(enrollment, AuditCause.Administrator(adminId)) }
    }

    @Test
    fun `revokeMfaMethod - Returns 404 when user not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller().revokeMfaMethod(userId, mfaId, mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `revokeMfaMethod - Returns 404 when MFA method not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { totpManager.findConfirmedEnrollmentOrNull(mfaId) } returns null
        coEvery { passkeyManager.findByIdOrNull(mfaId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller().revokeMfaMethod(userId, mfaId, mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `revokeMfaMethod - Deletes the passkey the identifier names where it names no TOTP enrollment`() = runTest {
        val passkey = mockPasskey()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { totpManager.findConfirmedEnrollmentOrNull(mfaId) } returns null
        coEvery { passkeyManager.findByIdOrNull(mfaId) } returns passkey
        coEvery { passkeyManager.deletePasskey(passkey, AuditCause.Administrator(adminId)) } returns Unit

        controller().revokeMfaMethod(userId, mfaId, authenticationOf(adminId))

        coVerify { passkeyManager.deletePasskey(passkey, AuditCause.Administrator(adminId)) }
    }

    @Test
    fun `revokeMfaMethod - Returns 404 when the passkey belongs to different user`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { totpManager.findConfirmedEnrollmentOrNull(mfaId) } returns null
        coEvery { passkeyManager.findByIdOrNull(mfaId) } returns mockPasskey(passkeyUserId = UUID.randomUUID())

        val exception = assertThrows<LocalizedHttpException> {
            controller().revokeMfaMethod(userId, mfaId, mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) { passkeyManager.deletePasskey(any(), any()) }
    }

    @Test
    fun `revokeMfaMethod - Returns 404 when enrollment belongs to different user`() = runTest {
        val otherUserId = UUID.randomUUID()
        val enrollment = mockEnrollment(enrollmentUserId = otherUserId)
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { totpManager.findConfirmedEnrollmentOrNull(mfaId) } returns enrollment

        val exception = assertThrows<LocalizedHttpException> {
            controller().revokeMfaMethod(userId, mfaId, mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `startEnrollment - Validates user, client and return URI, starts an admin-initiated session and returns the link`() =
        runTest {
            val client = mockk<Client>()
            val returnUri = URI.create("https://client.example.com/done")
            val flow = mockk<InteractiveFlow>()
            val session = mockk<OnGoingInteractiveFlowSession>()
            val steppedSession = mockk<OnGoingInteractiveFlowSession>()
            val redirectUri = URI.create("https://auth.example.com/flow/confirm?state=abc")

            coEvery { userManager.findByIdOrNull(userId) } returns user
            coEvery { clientManager.findClientByIdOrNull("client-id") } returns client
            every {
                clientRedirectUriManager.parseRequestedReturnUri(client, "https://client.example.com/done")
            } returns returnUri
            every { clientRedirectUriManager.parseRequestedReturnState(null) } returns null
            coEvery { authorizationFlowManager.getDefaultInteractiveFlow() } returns flow
            // Admin-initiated: the initiating client id must be null (rendered as "an administrator"). Keying
            // the stub on null means the test only reaches the assertion when the controller passes null.
            coEvery {
                mfaEnrollmentManager.startMfaEnrollmentSession(user, returnUri, null, flow, null)
            } returns session
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(steppedSession, InteractiveFlowStepPage.Confirm)
            coEvery {
                pageUriMapper.toRedirectUri(steppedSession, flow, InteractiveFlowStepPage.Confirm)
            } returns redirectUri

            val result = controller().startEnrollment(
                userId,
                observed,
                AdminUserMfaEnrollmentInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/done"
                )
            )

            assertEquals(redirectUri.toString(), result.redirectUrl)
            coVerify { interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observed) }
        }

    @Test
    fun `startEnrollment - Forwards the return state to the client return URI`() = runTest {
        val client = mockk<Client>()
        val returnUri = URI.create("https://client.example.com/account")
        val flow = mockk<InteractiveFlow>()
        val session = mockk<OnGoingInteractiveFlowSession>()
        val steppedSession = mockk<OnGoingInteractiveFlowSession>()
        val redirectUri = URI.create("https://auth.example.com/flow/confirm?state=abc")

        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { clientManager.findClientByIdOrNull("client-id") } returns client
        every { clientRedirectUriManager.parseRequestedReturnUri(client, null) } returns returnUri
        every { clientRedirectUriManager.parseRequestedReturnState("xyz") } returns "xyz"
        coEvery { authorizationFlowManager.getDefaultInteractiveFlow() } returns flow
        // The stub only matches (and thus drives the redirect) when the return state is threaded through.
        coEvery {
            mfaEnrollmentManager.startMfaEnrollmentSession(user, returnUri, "xyz", flow, null)
        } returns session
        coEvery { engine.advance(session) } returns
            InteractiveFlowStepResult(steppedSession, InteractiveFlowStepPage.Confirm)
        coEvery {
            pageUriMapper.toRedirectUri(steppedSession, flow, InteractiveFlowStepPage.Confirm)
        } returns redirectUri

        val result = controller().startEnrollment(
            userId,
            observed,
            AdminUserMfaEnrollmentInputResource(clientId = "client-id", returnState = "xyz")
        )

        assertEquals(redirectUri.toString(), result.redirectUrl)
    }

    @Test
    fun `startEnrollment - Fails with mfa_disabled and starts no session when MFA is disabled`() = runTest {
        val exception = assertThrows<BusinessException> {
            controller(mockk<DisabledMfaConfig>()).startEnrollment(
                userId,
                observed,
                AdminUserMfaEnrollmentInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/done"
                )
            )
        }

        assertEquals("admin.users.mfa.enrollment.mfa_disabled", exception.detailsId)
        coVerify(exactly = 0) {
            mfaEnrollmentManager.startMfaEnrollmentSession(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `startEnrollment - Returns 404 when user not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller().startEnrollment(
                userId,
                observed,
                AdminUserMfaEnrollmentInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/done"
                )
            )
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) {
            mfaEnrollmentManager.startMfaEnrollmentSession(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `startEnrollment - Returns 404 when client not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { clientManager.findClientByIdOrNull("client-id") } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller().startEnrollment(
                userId,
                observed,
                AdminUserMfaEnrollmentInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/done"
                )
            )
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) {
            mfaEnrollmentManager.startMfaEnrollmentSession(any(), any(), any(), any(), any())
        }
    }
}
