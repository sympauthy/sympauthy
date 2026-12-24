package com.sympauthy.api.flow.step.consent

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.api.flow.SimpleFlowResource
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.consent.ConsentInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class ConsentControllerTest {

    @MockK
    lateinit var consentStepManager: ConsentInteractiveFlowStepManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        ConsentController(consentStepManager, pageUriMapper, interactiveAuthFlowSessionControllerUtil)
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(
        InteractiveFlowStep.CONSENT,
        InteractiveFlowStepPage.Consent(listOf("profile", "email")),
        session
    )

    @Test
    fun `getConsent - Return the scopes the step asks about, with the ways out and back`() = runTest {
        val cancelUri = URI.create("https://auth.example.com/api/v1/flow/cancel?state=encoded-state")
        val backUrl = "https://auth.example.com/api/v1/flow/back?state=encoded-state&from=consent"
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns cancelUri
        coEvery {
            interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                session, current, "encoded-state", InteractiveFlowStep.CONSENT
            )
        } returns backUrl
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<ConsentFlowResource, ConsentFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONSENT), any(), any(), any()
                )
        } coAnswers {
            val run = arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
            ConsentFlowResource?>(3)
            val mapResultToResource = arg<suspend (ConsentFlowResource) -> ConsentFlowResource>(5)
            mapResultToResource(run(session, flow, current)!!)
        }

        val result = controller.getConsent(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals(listOf("profile", "email"), result.scopes)
        assertEquals(cancelUri.toString(), result.cancelUrl)
        assertEquals(backUrl, result.backUrl)
        assertNull(result.redirectUrl)
    }

    @Test
    fun `acceptConsent - Record the scopes the page asks about, against those it showed, and redirect`() = runTest {
        val redirectUri = URI.create("https://auth.example.com/flow/claims/edit?state=encoded-state")
        coEvery {
            consentStepManager.markAccepted(session, listOf("profile", "email"), listOf("email", "profile"))
        } returns mockk()
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect<SimpleFlowResource>(
                eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONSENT), any(), any()
            )
        } coAnswers {
            val update =
                arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) -> Any>(3)
            val mapRedirectUriToResource = arg<suspend (URI) -> SimpleFlowResource>(4)
            assertSame(session, update(session, flow, current))
            mapRedirectUriToResource(redirectUri)
        }

        val result = controller.acceptConsent(
            StateAuthentication("encoded-state"), observedRequestOf(), ConsentInputResource(listOf("email", "profile"))
        )

        assertEquals(redirectUri.toString(), result.redirectUrl)
        coVerify {
            consentStepManager.markAccepted(session, listOf("profile", "email"), listOf("email", "profile"))
        }
    }
}
