package com.sympauthy.api.flow.step.confirm

import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.manager.ConfirmInteractiveFlowStepManager
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.confirm.model.InteractiveFlowSessionStepConfirm
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class ConfirmControllerTest {

    @MockK
    lateinit var confirmManager: ConfirmInteractiveFlowStepManager

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        ConfirmController(confirmManager, pageUriMapper, interactiveAuthFlowSessionControllerUtil)
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(InteractiveFlowStep.CONFIRM, InteractiveFlowStepPage.Confirm)

    @Test
    fun `getConfirmation - Returns the action context (no re-auth ahead) while the confirmation is pending`() =
        runTest {
            val confirm = mockk<InteractiveFlowSessionStepConfirm> {
                    every { action } returns ConfirmActionType.ENROLL_MFA
            }
            val cancelUri = URI.create("https://auth.example.com/api/v1/flow/cancel?state=encoded-state")
            coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns cancelUri
            every { session.steps } returns
                listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)
            coEvery { confirmManager.fetchConfirmOrNull(session) } returns confirm
            coEvery {
                interactiveAuthFlowSessionControllerUtil
                    .fetchOnGoingSessionThenRunAndRedirect<ConfirmFlowResource, ConfirmFlowResource>(
                        eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONFIRM), any(), any(), any()
                    )
            } coAnswers {
                val run =
                    arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
                    ConfirmFlowResource?>(3)
                val mapResultToResource = arg<suspend (ConfirmFlowResource) -> ConfirmFlowResource>(5)
                mapResultToResource(run(session, flow, current)!!)
            }

            val result = controller.getConfirmation(StateAuthentication("encoded-state"), observedRequestOf())

            assertEquals("enroll_mfa", result.action)
            assertEquals(cancelUri.toString(), result.cancelUrl)
            assertFalse(result.requiresReauthentication)
            assertNull(result.redirectUrl)
        }

    @Test
    fun `getConfirmation - Flags requires_reauthentication when a re-auth step is still ahead`() = runTest {
        val confirm = mockk<InteractiveFlowSessionStepConfirm> {
            every { action } returns ConfirmActionType.LINK_PROVIDER
        }
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        every { session.steps } returns listOf(
            InteractiveFlowStep.CONFIRM,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.LINK_PROVIDER,
        )
        every { session.completedSteps } returns emptyList()
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns confirm
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<ConfirmFlowResource, ConfirmFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONFIRM), any(), any(), any()
                )
        } coAnswers {
            val run =
                    arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
                    ConfirmFlowResource?>(3)
            val mapResultToResource = arg<suspend (ConfirmFlowResource) -> ConfirmFlowResource>(5)
            mapResultToResource(run(session, flow, current)!!)
        }

        val result = controller.getConfirmation(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals("link_provider", result.action)
        assertTrue(result.requiresReauthentication)
    }

    @Test
    fun `getConfirmation - Redirects where the session holds no confirmation`() = runTest {
        val redirectUri = URI.create("https://auth.example.com/flow/mfa/enrollment?state=encoded-state")
        coEvery { confirmManager.fetchConfirmOrNull(session) } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionThenRunAndRedirect<ConfirmFlowResource, ConfirmFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONFIRM), any(), any(), any()
                )
        } coAnswers {
            val run =
                    arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) ->
                    ConfirmFlowResource?>(3)
            val mapRedirectUriToResource = arg<suspend (URI) -> ConfirmFlowResource>(4)
            assertNull(run(session, flow, current))
            mapRedirectUriToResource(redirectUri)
        }

        val result = controller.getConfirmation(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals(redirectUri.toString(), result.redirectUrl)
        assertNull(result.action)
    }

    @Test
    fun `confirm - Marks the confirmation and returns the next-step redirect URL`() = runTest {
        val redirectUri = URI.create("https://auth.example.com/flow/mfa/enrollment?state=encoded-state")
        coEvery { confirmManager.markConfirmed(session) } returns mockk()
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenUpdateAndRedirect<SimpleFlowResource>(
                eq("encoded-state"), any(), eq(InteractiveFlowRoute.CONFIRM), any(), any()
            )
        } coAnswers {
            val update =
                arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, InteractiveFlowCurrentStep) -> Any>(3)
            val mapRedirectUriToResource = arg<suspend (URI) -> SimpleFlowResource>(4)
            assertSame(session, update(session, flow, current))
            mapRedirectUriToResource(redirectUri)
        }

        val result = controller.confirm(StateAuthentication("encoded-state"), observedRequestOf())

        assertEquals(redirectUri.toString(), result.redirectUrl)
        coVerify { confirmManager.markConfirmed(session) }
    }
}
