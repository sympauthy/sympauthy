package com.sympauthy.business.flow.step.consent

import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ConsentInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var consentStepManager: ConsentInteractiveFlowStepManager

    @InjectMockKs
    lateinit var handler: ConsentInteractiveFlowStepHandler

    private val accountId = UUID.randomUUID()
    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()
    private val client = mockk<Client>()
    private val walkContext = mockk<InteractiveFlowWalkContext>()

    /** Stubs [session] as holding an account, and [walkContext] as reading the authorization it runs. */
    private fun signedIn() {
        every { session.userId } returns accountId
        coEvery { walkContext.fetchOAuth2() } returns oauth2
        coEvery { walkContext.getClient() } returns client
    }

    private fun accepted(vararg scopes: String) = InteractiveFlowSessionStepConsent(
        sessionId = UUID.randomUUID(),
        scopes = scopes.toList(),
        acceptedAt = LocalDateTime.now()
    )

    @Test
    fun `nextPageOrNull - Present the consent page listing the scopes it asks about`() = runTest {
        signedIn()
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null
        coEvery { consentStepManager.listScopesToAsk(accountId, oauth2, client) } returns listOf("profile", "email")

        assertEquals(
            InteractiveFlowStepPage.Consent(listOf("profile", "email")),
            handler.nextPageOrNull(session, walkContext)
        )
    }

    @Test
    fun `nextPageOrNull - Return null where the page asks about no scope`() = runTest {
        signedIn()
        coEvery { consentStepManager.listScopesToAsk(accountId, oauth2, client) } returns emptyList()

        assertNull(handler.nextPageOrNull(session, walkContext))
        coVerify(exactly = 0) { consentStepManager.fetchConsentOrNull(any()) }
    }

    @Test
    fun `nextPageOrNull - Return null once the end-user accepted every scope the page asks about`() = runTest {
        signedIn()
        coEvery { consentStepManager.listScopesToAsk(accountId, oauth2, client) } returns listOf("profile")
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns accepted("profile", "email")

        assertNull(handler.nextPageOrNull(session, walkContext))
    }

    @Test
    fun `nextPageOrNull - Present the page again where it asks about a scope the end-user did not accept`() = runTest {
        signedIn()
        coEvery { consentStepManager.listScopesToAsk(accountId, oauth2, client) } returns listOf("profile", "email")
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns accepted("email")

        assertEquals(
            InteractiveFlowStepPage.Consent(listOf("profile", "email")),
            handler.nextPageOrNull(session, walkContext)
        )
    }

    @Test
    fun `nextPageOrNull - Refuse a session holding no account`() = runTest {
        val anonymous = mockk<OnGoingInteractiveFlowSession> { every { userId } returns null }

        val exception = assertThrows<BusinessException> { handler.nextPageOrNull(anonymous, walkContext) }

        assertEquals("flow.consent.missing_user", exception.detailsId)
    }

    @Test
    fun `prepareUndo - Withdraw what the end-user accepted`() = runTest {
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns accepted("profile")
        coJustRun { consentStepManager.markWithdrawn(session) }

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(session, undo.apply(session))
        coVerify { consentStepManager.markWithdrawn(session) }
    }

    @Test
    fun `prepareUndo - Pass over a consent page never shown`() = runTest {
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns null

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `debugInformation - Name the scopes the end-user accepted and when`() = runTest {
        val consent = accepted("profile", "email")
        coEvery { consentStepManager.fetchConsentOrNull(session) } returns consent

        assertEquals(
            listOf(
                DebugInformation.TextList("accepted_scopes", listOf("profile", "email")),
                DebugInformation.Date("accepted_at", consent.acceptedAt)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Answer for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { consentStepManager.fetchConsentOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("accepted_scopes", "accepted_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
