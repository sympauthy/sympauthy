package com.sympauthy.api.flow

import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.manager.InteractiveFlowBackManager
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class BackControllerTest {

    @MockK
    lateinit var backManager: InteractiveFlowBackManager

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy { BackController(backManager, interactiveAuthFlowSessionControllerUtil) }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val current = InteractiveFlowCurrentStep(InteractiveFlowStep.CLAIMS, InteractiveFlowStepPage.CollectClaims)
    private val redirectUri = URI.create("https://ui.example.com/sign-in?state=encoded-state")

    /** The session the update answered, as the helper hands it to the engine. */
    private var updated: InteractiveFlowSession? = null

    private fun givenTheHelperRunsTheUpdate() {
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect<SimpleFlowResource>(
                    eq("encoded-state"), any(), any(), any()
                )
        } coAnswers {
            val update = arg<
                suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep?) ->
                InteractiveFlowSession
                >(2)
            val mapRedirectUriToResource = arg<suspend (URI) -> SimpleFlowResource>(3)
            updated = update(session, mockk(), current)
            mapRedirectUriToResource(redirectUri)
        }
    }

    @Test
    fun `goBack - Goes back from the step the page names, and answers where the session then stands`() = runTest {
        givenTheHelperRunsTheUpdate()
        val wentBack = mockk<OnGoingInteractiveFlowSession>()
        coEvery { backManager.goBack(session, current, InteractiveFlowStep.CLAIMS) } returns wentBack

        val result = controller.goBack(StateAuthentication("encoded-state"), observedRequestOf(), "claims")

        assertEquals(redirectUri.toString(), result.redirectUrl)
        assertSame(wentBack, updated)
    }

    @Test
    fun `goBack - Undoes nothing where the page names no step`() = runTest {
        givenTheHelperRunsTheUpdate()

        controller.goBack(StateAuthentication("encoded-state"), observedRequestOf(), "unknown")

        assertSame(session, updated)
        coVerify(exactly = 0) { backManager.goBack(any(), any(), any()) }
    }
}
