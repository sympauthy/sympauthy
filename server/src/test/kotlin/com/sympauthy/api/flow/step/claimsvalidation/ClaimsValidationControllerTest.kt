package com.sympauthy.api.flow.step.claimsvalidation

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.flow.resource.SimpleFlowResource
import com.sympauthy.api.flow.util.InteractiveFlowRoute
import com.sympauthy.api.mapper.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.claimsvalidation.manager.ClaimsValidationInteractiveFlowStepManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.user.model.User
import com.sympauthy.business.validationcode.manager.ValidationCodeManager
import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpStatus.BAD_REQUEST
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class ClaimsValidationControllerTest {

    @MockK
    lateinit var claimValidationManager: ClaimsValidationInteractiveFlowStepManager

    @MockK
    lateinit var validationCodeManager: ValidationCodeManager

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    @MockK
    lateinit var resourceMapper: ClaimsValidationFlowResultResourceMapper

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    private val controller by lazy {
        ClaimsValidationController(
            claimValidationManager,
            validationCodeManager,
            interactiveAuthFlowSessionControllerUtil,
            resourceMapper,
            pageUriMapper
        )
    }

    private val session = mockk<OnGoingInteractiveFlowSession>()
    private val flow = mockk<InteractiveFlow>()
    private val current = InteractiveFlowCurrentStep(
        InteractiveFlowStep.CLAIMS_VALIDATION, InteractiveFlowStepPage.ValidateClaims(ValidationCodeMedia.EMAIL)
    )
    private val user = mockk<User>()

    @Test
    fun `getValidationCodeToCollectForMedia - Refuses the Kotlin name of a media before reading the session`() =
        runTest {
            val exception = assertThrows<LocalizedHttpException> {
                controller.getValidationCodeToCollectForMedia(
                    StateAuthentication("encoded-state"),
                    observedRequestOf(),
                    "EMAIL"
                )
            }

            assertUnknownMedia(exception, media = "EMAIL")
            coVerify(exactly = 0) {
                interactiveAuthFlowSessionControllerUtil
                    .fetchOnGoingSessionWithUserThenRunAndRedirect<Any, ClaimsValidationFlowResource>(
                        any(), any(), any(), any(), any(), any()
                    )
            }
        }

    @Test
    fun `getValidationCodeToCollectForMedia - Publishes the configured code length beside the code`() = runTest {
        val validationCode = mockk<ValidationCode>()
        val resource = ClaimsValidationFlowResource(media = "email")
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionWithUserThenRunAndRedirect<
                ClaimsValidationFlowResource, ClaimsValidationFlowResource
                >(eq("encoded-state"), any(), eq(InteractiveFlowRoute.CLAIMS_VALIDATION), any(), any(), any())
        } coAnswers {
            val run = arg<
                suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User, InteractiveFlowCurrentStep) ->
                ClaimsValidationFlowResource?
                >(3)
            run(session, flow, user, current)!!
        }
        coEvery {
            claimValidationManager.getOrSendValidationCode(session, user, ValidationCodeMedia.EMAIL)
        } returns validationCode
        every { validationCodeManager.validationCodeLength } returns 8
        coEvery { pageUriMapper.getCancelUriOrNull(session, "encoded-state") } returns null
        coEvery {
            interactiveAuthFlowSessionControllerUtil.getBackUrlOrNull(
                session, current, "encoded-state", InteractiveFlowStep.CLAIMS_VALIDATION
            )
        } returns null
        every {
            resourceMapper.toFlowResource(validationCode, codeLength = 8, cancelUrl = null, backUrl = null)
        } returns resource

        val result = controller.getValidationCodeToCollectForMedia(
            StateAuthentication("encoded-state"),
            observedRequestOf(),
            "email"
        )

        assertEquals(resource, result)
    }

    @Test
    fun `validate - Validates the code through the media named`() = runTest {
        stubUpdate()
        coEvery {
            claimValidationManager.validateClaimsByCode(session, user, ValidationCodeMedia.EMAIL, "123456")
        } just Runs

        val result = controller.validate(
            StateAuthentication("encoded-state"),
            observedRequestOf(),
            ClaimValidationInputResource(media = "email", code = "123456")
        )

        assertEquals("https://example.com/next", result.redirectUrl)
    }

    @Test
    fun `validate - Refuses a media naming none before reading the session`() = runTest {
        val exception = assertThrows<LocalizedHttpException> {
            controller.validate(
                StateAuthentication("encoded-state"),
                observedRequestOf(),
                ClaimValidationInputResource(media = "pigeon", code = "123456")
            )
        }

        assertUnknownMedia(exception)
        coVerify(exactly = 0) {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithUserThenUpdateAndRedirect<SimpleFlowResource>(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `resendValidationCodes - Refuses a media naming none before reading the session`() = runTest {
        val exception = assertThrows<LocalizedHttpException> {
            controller.resendValidationCodes(
                StateAuthentication("encoded-state"),
                observedRequestOf(),
                ResendClaimsValidationInputResource(media = "pigeon")
            )
        }

        assertUnknownMedia(exception)
        coVerify(exactly = 0) {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithUserThenRun<ResendClaimsValidationCodeResultResource>(
                    any(), any(), any(), any(), any()
                )
        }
    }

    @Test
    fun `resendValidationCodes - Answers off its step that nothing was resent through the media`() = runTest {
        val resource = ResendClaimsValidationCodeResultResource(media = "email", resent = false)
        every { resourceMapper.toResendResultResource(ValidationCodeMedia.EMAIL, false, null) } returns resource
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithUserThenRun<ResendClaimsValidationCodeResultResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.CLAIMS_VALIDATION), any(), any()
                )
        } coAnswers {
            arg<suspend (InteractiveFlowSession, InteractiveFlow) -> ResendClaimsValidationCodeResultResource>(4)(
                mockk(),
                mockk()
            )
        }

        val result = controller.resendValidationCodes(
            StateAuthentication("encoded-state"),
            observedRequestOf(),
            ResendClaimsValidationInputResource(media = "email")
        )

        assertSame(resource, result)
    }

    private fun stubUpdate() {
        coEvery {
            interactiveAuthFlowSessionControllerUtil
                .fetchOnGoingSessionWithUserThenUpdateAndRedirect<SimpleFlowResource>(
                    eq("encoded-state"), any(), eq(InteractiveFlowRoute.CLAIMS_VALIDATION), any(), any()
                )
        } coAnswers {
            val update =
                arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow, User) -> InteractiveFlowSession>(3)
            val mapRedirectUriToResource = arg<suspend (URI) -> SimpleFlowResource>(4)
            update(session, flow, user)
            mapRedirectUriToResource(URI.create("https://example.com/next"))
        }
    }

    private fun assertUnknownMedia(exception: LocalizedHttpException, media: String = "pigeon") {
        assertEquals(BAD_REQUEST, exception.status)
        assertTrue(exception.recoverable)
        assertEquals("flow.claim_validation.unknown_media", exception.detailsId)
        assertEquals("description.flow.claim_validation.unknown_media", exception.descriptionId)
        assertEquals(media, exception.values["media"])
        assertEquals("email, sms", exception.values["supportedValues"])
    }
}
