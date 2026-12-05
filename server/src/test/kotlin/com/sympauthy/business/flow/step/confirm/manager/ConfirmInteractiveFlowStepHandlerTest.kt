package com.sympauthy.business.flow.step.confirm.manager

import com.sympauthy.business.flow.model.DebugInformation
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedUndo
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.confirm.model.InteractiveFlowSessionStepConfirm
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
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ConfirmInteractiveFlowStepHandlerTest {

    @MockK
    lateinit var confirmManager: ConfirmInteractiveFlowStepManager

    @InjectMockKs
    lateinit var handler: ConfirmInteractiveFlowStepHandler

    private val session = mockk<OnGoingInteractiveFlowSession>()

    @Test
    fun `prepareUndo - Takes the approval back`() = runTest {
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns mockk { every { confirmed } returns true }
        coJustRun { confirmManager.markUnconfirmed(session) }

        val undo = handler.prepareUndo(session) as PreparedUndo.Apply

        assertSame(session, undo.apply(session))
        coVerify { confirmManager.markUnconfirmed(session) }
    }

    @Test
    fun `prepareUndo - Passes over a confirmation not given`() = runTest {
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns null

        assertEquals(PreparedUndo.Pass, handler.prepareUndo(session))
    }

    @Test
    fun `nextPageOrNull - Returns Confirm when the session carries no confirm record`() = runTest {
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns null

        assertEquals(InteractiveFlowStepPage.Confirm, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Returns Confirm while the confirmation is still pending`() = runTest {
        val confirm = mockk<InteractiveFlowSessionStepConfirm> { coEvery { confirmed } returns false }
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns confirm

        assertEquals(InteractiveFlowStepPage.Confirm, handler.nextPageOrNull(session))
    }

    @Test
    fun `nextPageOrNull - Returns null once the end-user has confirmed`() = runTest {
        val confirm = mockk<InteractiveFlowSessionStepConfirm> { coEvery { confirmed } returns true }
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns confirm

        assertNull(handler.nextPageOrNull(session))
    }

    @Test
    fun `debugInformation - Names the action, the client that asked and when it was approved`() = runTest {
        val confirmedDate = LocalDateTime.now()
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns InteractiveFlowSessionStepConfirm(
            sessionId = UUID.randomUUID(),
            action = ConfirmActionType.LINK_PROVIDER,
            clientId = "web-app",
            confirmedDate = confirmedDate
        )

        assertEquals(
            listOf(
                DebugInformation.Text("action", "link_provider"),
                DebugInformation.Text("initiated_by", "client"),
                DebugInformation.Text("client_id", "web-app"),
                DebugInformation.Date("confirmed_at", confirmedDate)
            ),
            handler.debugInformation(session)
        )
    }

    @Test
    fun `debugInformation - Says an administrator asked when the record names no client`() = runTest {
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns InteractiveFlowSessionStepConfirm(
            sessionId = UUID.randomUUID(),
            action = ConfirmActionType.ENROLL_MFA,
            clientId = null,
            confirmedDate = null
        )

        val information = handler.debugInformation(session)

        assertEquals("admin", information.first { it.code == "initiated_by" }.value)
        assertNull(information.first { it.code == "client_id" }.value)
        assertNull(information.first { it.code == "confirmed_at" }.value)
    }

    @Test
    fun `debugInformation - Emits every code with no value when the session carries no confirm record`() =
        runTest {
            coEvery { confirmManager.fetchConfirmOrNull(session) } returns null

            val information = handler.debugInformation(session)

            assertEquals(listOf("action", "initiated_by", "client_id", "confirmed_at"), information.map { it.code })
            assertTrue(information.all { it.value == null })
        }

    @Test
    fun `debugInformation - Answers for a session that has no user and reached a terminal status`() = runTest {
        val failed = mockk<FailedInteractiveFlowSession>()
        coEvery { confirmManager.fetchConfirmOrNull(failed) } returns null

        val information = handler.debugInformation(failed)

        assertEquals(listOf("action", "initiated_by", "client_id", "confirmed_at"), information.map { it.code })
        assertTrue(information.all { it.value == null })
    }
}
