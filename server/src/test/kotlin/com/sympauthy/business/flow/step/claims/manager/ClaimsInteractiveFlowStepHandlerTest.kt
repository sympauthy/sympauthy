package com.sympauthy.business.flow.step.claims.manager

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.coAssertThrowsBusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionTypeOAuth2Authorize
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class ClaimsInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var claimsManager: ClaimsInteractiveFlowStepManager

    @InjectMockKs
    lateinit var handler: ClaimsInteractiveFlowStepHandler

    private val accountId = UUID.randomUUID()
    private val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize>()

    @Test
    fun `nextPageOrNull - Returns CollectClaims while a claim is missing`() = runTest {
        val session = sessionHoldingAnAccount()
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { claimsManager.listMissingClaims(session, accountId, oauth2) } returns listOf(mockk<EnabledClaim>())

        assertEquals(InteractiveFlowStepPage.CollectClaims, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Returns null once no claim is missing`() = runTest {
        val session = sessionHoldingAnAccount()
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { claimsManager.listMissingClaims(session, accountId, oauth2) } returns emptyList()

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Refuses a session holding no account`() = runTest {
        // Neither manager is stubbed: reaching the assertion proves the refusal came before either was asked.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
        }

        coAssertThrowsBusinessException("flow.claims.missing_user") {
            handler.nextPageOrNull(session)
        }
    }

    @Test
    fun `debugInformation - Names the claims still missing`() = runTest {
        val session = authorizationSession()
        coEvery { authorizationManager.fetchOAuth2OrNull(session) } returns oauth2
        coEvery { claimsManager.listMissingClaims(session, accountId, oauth2) } returns listOf(
            claimOf("email"),
            claimOf("given_name")
        )

        assertEquals(
            listOf(DebugInformation.TextList("missing_claims", listOf("email", "given_name"))),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Names no claim once none is missing`() = runTest {
        val session = authorizationSession()
        coEvery { authorizationManager.fetchOAuth2OrNull(session) } returns oauth2
        coEvery { claimsManager.listMissingClaims(session, accountId, oauth2) } returns emptyList()

        assertEquals(
            listOf(DebugInformation.TextList("missing_claims", emptyList())),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session holding no account`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns null
        }

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session no longer running`() = runTest {
        // Nothing is stubbed on the session: reaching the assertion proves none of it was read.
        val session = mockk<FailedInteractiveFlowSession>()

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value for a session carrying no OAuth2 record`() = runTest {
        val session = authorizationSession()
        coEvery { authorizationManager.fetchOAuth2OrNull(session) } returns null

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value where the authorization cannot be read back`() = runTest {
        val session = authorizationSession()
        coEvery { authorizationManager.fetchOAuth2OrNull(session) } throws internalBusinessExceptionOf(
            "mapper.interactive_flow_session_type_oauth2_authorize.invalid_property",
            "property" to "clientId"
        )

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Emits the code with no value where the client is no longer configured`() = runTest {
        val session = authorizationSession()
        coEvery { authorizationManager.fetchOAuth2OrNull(session) } returns oauth2
        coEvery { claimsManager.listMissingClaims(session, accountId, oauth2) } throws businessExceptionOf(
            "client.invalid_client_id"
        )

        assertEquals(UNSET, handler.debugInformation(session))
    }

    @Test
    fun `debugInformation - Answers without reading a record for a session running another type`() = runTest {
        // authorizationManager is left unstubbed: reaching the assertion proves the read the fetch would have
        // refused was never made.
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns accountId
            every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
        }

        assertEquals(UNSET, handler.debugInformation(session))
    }

    private fun sessionHoldingAnAccount() = mockk<OnGoingInteractiveFlowSession> {
        every { userId } returns accountId
    }

    private fun authorizationSession() = mockk<OnGoingInteractiveFlowSession> {
        every { userId } returns accountId
        every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
    }

    private fun claimOf(id: String) = mockk<EnabledClaim> {
        every { this@mockk.id } returns id
    }

    private companion object {
        val UNSET = listOf(DebugInformation.TextList("missing_claims", null))
    }
}
