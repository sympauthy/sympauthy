package com.sympauthy.business.flow.step.linkprovider

import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.provider.InteractiveFlowSessionProvider
import com.sympauthy.business.flow.provider.InteractiveFlowSessionProviderManager
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.provider.ProviderUserInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class LinkProviderInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowStepManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var providerManager: InteractiveFlowSessionProviderManager

    @InjectMockKs
    lateinit var handler: LinkProviderInteractiveFlowStepHandler

    private fun session(userId: UUID): OnGoingInteractiveFlowSession {
        val sessionId = UUID.randomUUID()
        return mockk {
            every { id } returns sessionId
            every { this@mockk.userId } returns userId
        }
    }

    /** The debug read never reaches for the user, so a session mock that stubs one is over-stubbed. */
    private fun sessionWithoutUser(): OnGoingInteractiveFlowSession {
        val sessionId = UUID.randomUUID()
        return mockk { every { id } returns sessionId }
    }

    @Test
    fun `prepareUndo - Stop at a provider linked`() = runTest {
        assertEquals(PreparedUndo.Stop, handler.prepareUndo(mockk()))
    }

    @Test
    fun `nextPageOrNull - Drive to the target provider authorization when not yet linked`() = runTest {
        val userId = UUID.randomUUID()
        val session = session(userId)
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(sessionId = session.id, providerId = "target-provider")
        coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "target-provider") } returns null

        val step = handler.nextPageOrNull(session, mockk())

        assertEquals(InteractiveFlowStepPage.AuthorizeProvider("target-provider"), step)
    }

    @Test
    fun `nextPageOrNull - Resolve once the target provider is linked to the session user`() = runTest {
        val userId = UUID.randomUUID()
        val session = session(userId)
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(sessionId = session.id, providerId = "target-provider")
        coEvery { providerClaimsManager.findByUserIdAndProviderIdOrNull(userId, "target-provider") } returns
            mockk<ProviderUserInfo>()

        assertNull(handler.nextPageOrNull(session, mockk()))
    }

    @Test
    fun `nextPageOrNull - Ask for nothing while the session has no user`() = runTest {
        val session = sessionWithoutUser()
        every { session.userId } returns null
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(sessionId = session.id, providerId = "target-provider")

        assertNull(handler.nextPageOrNull(session, mockk()))
        coVerify(exactly = 0) { providerClaimsManager.findByUserIdAndProviderIdOrNull(any(), any()) }
    }

    @Test
    fun `debugInformation - Name the target, the identity bound to it and the provider in flight`() = runTest {
        val session = sessionWithoutUser()
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(
                sessionId = session.id,
                providerId = "target-provider",
                subject = "subject"
            )
        coEvery { providerManager.fetchProviderOrNull(session) } returns
            InteractiveFlowSessionProvider(
                sessionId = session.id,
                providerId = "target-provider",
                providerCodeVerifier = "verifier",
                redirectDate = LocalDateTime.now()
            )

        assertEquals(
            listOf(
                DebugInformation.Text("target_provider_id", "target-provider"),
                DebugInformation.Text("target_subject", "subject"),
                DebugInformation.Text("authorizing_provider_id", "target-provider")
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emit no provider in flight while none is`() = runTest {
        val session = sessionWithoutUser()
        coEvery { linkProviderManager.fetchLinkProviderOrNull(session) } returns
            InteractiveFlowSessionStepLinkProvider(sessionId = session.id, providerId = "target-provider")
        coEvery { providerManager.fetchProviderOrNull(session) } returns null

        val information = handler.debugInformation(session)

        assertNull(information.first { it.code == "authorizing_provider_id" }.value)
    }

    @Test
    fun `debugInformation - Answer for a session with no record that reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { linkProviderManager.fetchLinkProviderOrNull(failed) } returns null
        coEvery { providerManager.fetchProviderOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(
            listOf("target_provider_id", "target_subject", "authorizing_provider_id"),
            information.map { it.code }
        )
        assertTrue(information.all { it.value == null })
    }
}
