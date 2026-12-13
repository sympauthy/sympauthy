package com.sympauthy.api.flow

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ContextControllerTest {

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @MockK
    lateinit var sessionContextResourceMapper: SessionContextResourceMapper

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    private val controller by lazy {
        ContextController(interactiveAuthFlowSessionControllerUtil, sessionContextResourceMapper, sessionManager)
    }

    private val observed = observedRequestOf()

    @Test
    fun `getContext - Answer the context of the session the state resolves to, whatever it has become`() = runTest {
        val session = mockk<FailedInteractiveFlowSession>()
        val resource = SessionContextResource(uiLocales = listOf("fr"))
        // Matching only the observed request the controller bound is what proves it was threaded through.
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchSessionOrNull("encoded-state", refEq(observed))
        } returns session
        coEvery { sessionContextResourceMapper.toResource(session) } returns resource

        assertSame(resource, controller.getContext(StateAuthentication("encoded-state"), observed))
    }

    @Test
    fun `getContext - Answer an empty context where the state resolves to no session`() = runTest {
        val resource = SessionContextResource()
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchSessionOrNull("encoded-state", refEq(observed))
        } returns null
        coEvery { sessionContextResourceMapper.toResource(null) } returns resource

        assertSame(resource, controller.getContext(StateAuthentication("encoded-state"), observed))
    }

    @Test
    fun `updateContext - Record what the pages said of their browser and answer the context it leaves`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val updated = mockk<OnGoingInteractiveFlowSession>()
        val resource = SessionContextResource(passkey = false)
        stubOnGoingSession(session)
        coEvery { sessionManager.setPasskeyUsable(session, false) } returns updated
        coEvery { sessionContextResourceMapper.toResource(updated) } returns resource

        val result = controller.updateContext(
            StateAuthentication("encoded-state"), observed, SessionContextInputResource(passkey = false)
        )

        assertSame(resource, result)
    }

    @Test
    fun `updateContext - Change nothing where the body says nothing of a passkey`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val resource = SessionContextResource()
        stubOnGoingSession(session)
        coEvery { sessionContextResourceMapper.toResource(session) } returns resource

        val result = controller.updateContext(
            StateAuthentication("encoded-state"), observed, SessionContextInputResource(passkey = null)
        )

        assertSame(resource, result)
        coVerify(exactly = 0) { sessionManager.setPasskeyUsable(any(), any()) }
    }

    private fun stubOnGoingSession(session: OnGoingInteractiveFlowSession) {
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun<InteractiveFlowSession>(
                eq("encoded-state"), refEq(observed), any()
            )
        } coAnswers {
            arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> InteractiveFlowSession>(2)(
                session, mockk()
            )
        }
    }
}
