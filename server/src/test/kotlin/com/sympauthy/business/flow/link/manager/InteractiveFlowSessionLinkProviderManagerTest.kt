package com.sympauthy.business.flow.link.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.mapper.InteractiveFlowSessionLinkProviderMapper
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.ConfirmActionType
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.reauth.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import com.sympauthy.data.repository.InteractiveFlowSessionLinkProviderRepository
import io.mockk.*
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionLinkProviderManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var confirmManager: InteractiveFlowSessionConfirmManager

    @MockK
    lateinit var reauthenticationManager: InteractiveFlowSessionReauthenticationManager

    @MockK
    lateinit var linkProviderRepository: InteractiveFlowSessionLinkProviderRepository

    @MockK
    lateinit var linkProviderMapper: InteractiveFlowSessionLinkProviderMapper

    @MockK
    lateinit var userManager: UserManager

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionLinkProviderManager

    private fun stubStart(
        sessionId: UUID,
        userId: UUID,
        returnUri: URI,
        returnState: String?,
        initiatingClientId: String?,
        flow: AuthorizationFlow,
    ): OnGoingInteractiveFlowSession {
        val newSession = mockk<OnGoingInteractiveFlowSession>()
        val withUser = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        coEvery {
            sessionManager.newSession(
                purposes = listOf(
                    InteractiveFlowPurpose.CONFIRM,
                    InteractiveFlowPurpose.REAUTHENTICATION,
                    InteractiveFlowPurpose.LINK_PROVIDER,
                ),
                initiatingPurpose = InteractiveFlowPurpose.LINK_PROVIDER,
                initiatingClientId = initiatingClientId,
                flow = flow,
                handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN, returnState),
            )
        } returns newSession
        coJustRun { userManager.checkPromoted(any<UUID>()) }
        coEvery { sessionManager.setAuthenticatedUserId(newSession, userId) } returns withUser
        coEvery {
            confirmManager.setConfirm(withUser, ConfirmActionType.LINK_PROVIDER, initiatingClientId)
        } returns mockk()
        coEvery { reauthenticationManager.saveReauthentication(withUser, match { it.id == userId }) } returns mockk()
        coEvery { linkProviderRepository.findBySessionId(sessionId) } returns null
        coEvery { linkProviderRepository.save(any()) } returns mockk()
        every { linkProviderMapper.toInteractiveFlowSessionLinkProvider(any()) } returns mockk()
        return withUser
    }

    @Test
    fun `startLinkProviderSession - Builds a CONFIRM REAUTHENTICATION LINK_PROVIDER session and stores the intent`() =
        runTest {
            val userId = UUID.randomUUID()
            val sessionId = UUID.randomUUID()
            val returnUri = URI.create("https://client.example.com/linked")
            val flow = mockk<AuthorizationFlow>()
            val withUser = stubStart(sessionId, userId, returnUri, "xyz", "client-id", flow)

            val result = manager.startLinkProviderSession(
                user = userOf(userId),
                providerId = "target-provider",
                returnUri = returnUri,
                returnState = "xyz",
                flow = flow,
                initiatingClientId = "client-id",
            )

            assertSame(withUser, result)
            coVerify { confirmManager.setConfirm(withUser, ConfirmActionType.LINK_PROVIDER, "client-id") }
            coVerify { reauthenticationManager.saveReauthentication(withUser, match { it.id == userId }) }
            coVerify {
                linkProviderRepository.save(withArg {
                    assertEquals(sessionId, it.sessionId)
                    assertEquals("target-provider", it.providerId)
                    assertNull(it.subject, "a link a client starts links whichever identity comes back")
                })
            }
        }

    @Test
    fun `startLinkProviderSession - Stores a null client id for an admin-initiated link`() = runTest {
        val userId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val returnUri = URI.create("https://client.example.com/linked")
        val flow = mockk<AuthorizationFlow>()
        // Admin-initiated: the confirm record must carry a null client id (rendered as "an administrator").
        stubStart(sessionId, userId, returnUri, null, null, flow)

        manager.startLinkProviderSession(
            user = userOf(userId),
            providerId = "target-provider",
            returnUri = returnUri,
            returnState = null,
            flow = flow,
            initiatingClientId = null,
        )

        coVerify { confirmManager.setConfirm(any(), ConfirmActionType.LINK_PROVIDER, null) }
    }

    @Test
    fun `insertLinkProviderGates - Puts the re-authentication then the link in front of the authorization`() =
        runTest {
            val userId = UUID.randomUUID()
            val sessionId = UUID.randomUUID()
            val user = userOf(userId)
            val session = mockk<OnGoingInteractiveFlowSession> {
                every { initiatingPurpose } returns InteractiveFlowPurpose.OAUTH2_AUTHORIZE
            }
            val reauthenticating = mockk<OnGoingInteractiveFlowSession>()
            val gated = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
            coJustRun { userManager.checkPromoted(userId) }
            coEvery {
                sessionManager.insertPurposeBefore(
                    session,
                    InteractiveFlowPurpose.REAUTHENTICATION,
                    InteractiveFlowPurpose.OAUTH2_AUTHORIZE
                )
            } returns reauthenticating
            coEvery {
                sessionManager.insertPurposeBefore(
                    reauthenticating,
                    InteractiveFlowPurpose.LINK_PROVIDER,
                    InteractiveFlowPurpose.OAUTH2_AUTHORIZE
                )
            } returns gated
            coEvery { reauthenticationManager.saveReauthentication(gated, user) } returns mockk()
            coEvery { linkProviderRepository.findBySessionId(sessionId) } returns null
            coEvery { linkProviderRepository.save(any()) } returns mockk()
            every { linkProviderMapper.toInteractiveFlowSessionLinkProvider(any()) } returns mockk()

            assertSame(gated, manager.insertLinkProviderGates(session, user, "target-provider", "subject"))

            coVerifyOrder {
                userManager.checkPromoted(userId)
                sessionManager.insertPurposeBefore(session, any(), any())
            }
            coVerify(exactly = 0) { sessionManager.setAuthenticatedUserId(any(), any(), any()) }
            coVerify {
                linkProviderRepository.save(withArg {
                    assertEquals(sessionId, it.sessionId)
                    assertEquals("target-provider", it.providerId)
                    assertEquals("subject", it.subject)
                })
            }
        }

    @Test
    fun `insertLinkProviderGates - Writes nothing for an account a session is still signing up`() = runTest {
        val userId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { userManager.checkPromoted(userId) } throws businessExceptionOf("user.not_promoted")

        assertThrows<BusinessException> {
            manager.insertLinkProviderGates(session, userOf(userId), "target-provider", "subject")
        }

        coVerify(exactly = 0) { sessionManager.insertPurposeBefore(any(), any(), any()) }
        coVerify(exactly = 0) { reauthenticationManager.saveReauthentication(any(), any()) }
        coVerify(exactly = 0) { linkProviderRepository.save(any()) }
    }

    private fun userOf(userId: UUID) =
        User(id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null)
}
