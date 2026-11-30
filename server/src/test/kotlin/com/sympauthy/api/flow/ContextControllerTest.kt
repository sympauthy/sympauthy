package com.sympauthy.api.flow

import com.sympauthy.api.flow.mapper.SessionContextResourceMapper
import com.sympauthy.api.flow.resource.SessionContextResource
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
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

    private val controller by lazy {
        ContextController(interactiveAuthFlowSessionControllerUtil, sessionContextResourceMapper)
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
}
