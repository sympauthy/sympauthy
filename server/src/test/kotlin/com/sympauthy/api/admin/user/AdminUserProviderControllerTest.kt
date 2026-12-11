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
import com.sympauthy.business.collection.Page
import com.sympauthy.business.collection.PageParams
import com.sympauthy.business.collection.UserProviderCollectionManager
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowStepResult
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.linkprovider.LinkProviderInteractiveFlowTypeManager
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.provider.ProviderUserInfo
import com.sympauthy.business.provider.RawProviderClaims
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.token.AuthenticationToken
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.security.UserAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class AdminUserProviderControllerTest {

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var userProviderCollectionManager: UserProviderCollectionManager

    @MockK
    lateinit var authorizationFlowManager: AuthorizationFlowManager

    @MockK
    lateinit var clientRedirectUriManager: ClientRedirectUriManager

    @MockK
    lateinit var clientManager: ClientManager

    @MockK
    lateinit var providerManager: ProviderManager

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowTypeManager

    @MockK
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var userProviderMapper: AdminUserProviderResourceMapper

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @MockK(relaxed = true)
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @InjectMockKs
    lateinit var controller: AdminUserProviderController

    private val observed = observedRequestOf()
    private val userId: UUID = UUID.randomUUID()
    private val adminId: UUID = UUID.randomUUID()
    private val user = mockk<User>()
    private val linkedAt: LocalDateTime = LocalDateTime.of(2026, 1, 15, 14, 30, 0)

    private val lastFetchedAt: LocalDateTime = LocalDateTime.of(2026, 3, 2, 9, 0, 0)

    private fun authenticationOf(userId: UUID): UserAuthentication = mockk {
        every { authenticationToken } returns mockk<AuthenticationToken> {
            every { grant } returns mockk { every { this@mockk.userId } returns userId }
        }
    }

    private fun mockProviderUserInfo(
        providerId: String = "discord",
        subject: String = "123456789012345678",
        linkDate: LocalDateTime = linkedAt
    ): ProviderUserInfo = ProviderUserInfo(
        providerId = providerId,
        userId = userId,
        linkDate = linkDate,
        fetchDate = lastFetchedAt,
        changeDate = lastFetchedAt,
        sessionId = null,
        userInfo = RawProviderClaims(subject = subject)
    )

    @Test
    fun `listProviders - Map every provider the page holds, and the page it came in`() = runTest {
        val providerInfo = mockProviderUserInfo()
        val resource = AdminUserProviderResource(
            providerId = "discord",
            subject = "123456789012345678",
            linkedAt = linkedAt
        )
        coEvery { userProviderCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery {
            userProviderCollectionManager.listUserProviders(user, any(), PageParams(0, 20))
        } returns Page(items = listOf(providerInfo), page = 3, size = 7, total = 42)
        every { userProviderMapper.toResource(providerInfo) } returns resource

        val result = controller.listProviders(collectionRequest(), userId, null, null, null, null)

        assertSame(resource, result.providers.single())
        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }

    @Test
    fun `listProviders - Returns 404 when user not found`() = runTest {
        coEvery { userProviderCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.listProviders(collectionRequest(), userId, null, null, null, null)
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `listProviders - Returns empty list when user has no providers`() = runTest {
        coEvery { userProviderCollectionManager.capabilities() } returns noCapabilities()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery {
            userProviderCollectionManager.listUserProviders(user, any(), PageParams(0, 20))
        } returns Page(items = emptyList(), page = 0, size = 20, total = 0)

        val result = controller.listProviders(collectionRequest(), userId, null, null, null, null)

        assertTrue(result.providers.isEmpty())
        assertEquals(0, result.total)
    }

    @Test
    fun `unlinkProvider - Deletes the provider link`() = runTest {
        val providerInfo = mockProviderUserInfo()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "discord") } returns providerInfo
        coEvery {
            providerClaimsManager.deleteProviderLink(providerInfo, AuditCause.Administrator(adminId))
        } returns 1

        controller.unlinkProvider(userId, "discord", authenticationOf(adminId))

        coVerify { providerClaimsManager.deleteProviderLink(providerInfo, AuditCause.Administrator(adminId)) }
    }

    @Test
    fun `unlinkProvider - Returns 404 when user not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.unlinkProvider(userId, "discord", mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `unlinkProvider - Returns 404 when provider link not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "discord") } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.unlinkProvider(userId, "discord", mockk<UserAuthentication>())
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }

    @Test
    fun `startLink - Validates user, client, provider and URI, starts an admin-initiated link session`() = runTest {
        val client = mockk<Client>()
        val returnUri = URI.create("https://client.example.com/linked")
        val flow = mockk<InteractiveFlow>()
        val session = mockk<OnGoingInteractiveFlowSession>()
        val steppedSession = mockk<OnGoingInteractiveFlowSession>()
        val nextUri = URI.create("https://auth.example.com/flow/confirm?state=abc")

        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { clientManager.findClientByIdOrNull("client-id") } returns client
        coEvery { providerManager.listEnabledProviders() } returns
            listOf(mockk<EnabledProvider> { every { id } returns "discord" })
        every {
            clientRedirectUriManager.parseRequestedReturnUri(client, "https://client.example.com/linked")
        } returns returnUri
        every { clientRedirectUriManager.parseRequestedReturnState(null) } returns null
        coEvery { authorizationFlowManager.getDefaultInteractiveFlow() } returns flow
        // Admin-initiated: initiatingClientId must be null (confirmation shows "an administrator").
        coEvery {
            linkProviderManager.startLinkProviderSession(user, "discord", returnUri, null, flow, null)
        } returns session
        coEvery { engine.advance(session) } returns
            InteractiveFlowStepResult(steppedSession, InteractiveFlowStepPage.Confirm)
        coEvery { pageUriMapper.toRedirectUri(steppedSession, flow, InteractiveFlowStepPage.Confirm) } returns nextUri

        val result = controller.startLink(
            userId,
            "discord",
            observed,
            AdminUserProviderLinkInputResource(
                clientId = "client-id",
                returnUri = "https://client.example.com/linked"
            )
        )

        assertEquals(nextUri.toString(), result.redirectUrl)
        coVerify { interactiveAuthFlowSessionControllerUtil.observeStartedSession(session, observed) }
        coVerify {
            linkProviderManager.startLinkProviderSession(user, "discord", returnUri, null, flow, null)
        }
    }

    @Test
    fun `startLink - Returns 404 when the user is not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.startLink(
                userId,
                "discord",
                observed,
                AdminUserProviderLinkInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/linked"
                )
            )
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) {
            linkProviderManager.startLinkProviderSession(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `startLink - Returns 404 when the named client is not found`() = runTest {
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { clientManager.findClientByIdOrNull("missing-client") } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.startLink(
                userId,
                "discord",
                observed,
                AdminUserProviderLinkInputResource(
                    clientId = "missing-client",
                    returnUri = "https://client.example.com/linked"
                )
            )
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) {
            linkProviderManager.startLinkProviderSession(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `startLink - Returns 404 and starts no session for an unknown provider`() = runTest {
        val client = mockk<Client>()
        coEvery { userManager.findByIdOrNull(userId) } returns user
        coEvery { clientManager.findClientByIdOrNull("client-id") } returns client
        // No enabled provider matches the path id -> orNotFound() -> 404, coherent with unknown user/client.
        coEvery { providerManager.listEnabledProviders() } returns emptyList()

        val exception = assertThrows<LocalizedHttpException> {
            controller.startLink(
                userId,
                "bad-provider",
                observed,
                AdminUserProviderLinkInputResource(
                    clientId = "client-id",
                    returnUri = "https://client.example.com/linked"
                )
            )
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        coVerify(exactly = 0) {
            linkProviderManager.startLinkProviderSession(any(), any(), any(), any(), any(), any())
        }
    }
}
