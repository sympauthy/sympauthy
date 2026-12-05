package com.sympauthy.api.mapper

import com.sympauthy.business.authorization.manager.AuthorizationCodeManager
import com.sympauthy.business.authorization.model.AuthorizationCode
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.ResetPasswordPages
import com.sympauthy.business.flow.type.oauth2authorize.manager.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.flow.type.oauth2authorize.model.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.oauth2.model.OAuth2ErrorCode.INVALID_SCOPE
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.config.model.EnabledUrlsConfig
import com.sympauthy.config.model.UrlsConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowStepPageUriMapperTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager

    @MockK
    lateinit var authorizationCodeManager: AuthorizationCodeManager

    @MockK
    lateinit var uncheckedUrlsConfig: UrlsConfig

    @SpyK
    @InjectMockKs
    lateinit var mapper: InteractiveFlowStepPageUriMapper

    private val authorizationCodeHandBack = InteractiveFlowHandBack(
        uri = URI.create("https://www.example.com"),
        type = InteractiveFlowRedirectType.AUTHORIZATION_CODE
    )

    private val plainHandBack = InteractiveFlowHandBack(
        uri = URI.create("https://client.example.com/account"),
        type = InteractiveFlowRedirectType.PLAIN,
        returnState = "xyz"
    )

    private val oauth2 = InteractiveFlowSessionTypeOAuth2Authorize(
        sessionId = UUID.randomUUID(),
        clientId = "test-client",
        redirectUri = "https://www.example.com",
        requestedScopes = emptyList(),
        state = "clientState"
    )

    /**
     * A mapper reading the URLs of a deployment served at `https://auth.example.com`.
     */
    private fun urlsMapper() = InteractiveFlowStepPageUriMapper(
        sessionManager,
        authorizationManager,
        authorizationCodeManager,
        EnabledUrlsConfig(root = URI.create("https://auth.example.com"))
    )

    @Test
    fun `toRedirectUri - CollectClaims maps to collectClaimsUri with state appended`() = runTest {
        val uri = URI.create("https://www.example.com/collect-claims")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { collectClaimsUri } returns uri }
        coEvery { mapper.appendState(session, uri) } returns uri

        val result = mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.CollectClaims)

        assertEquals(uri, result)
    }

    @Test
    fun `toRedirectUri - Confirm maps to confirmUri with state appended`() = runTest {
        val uri = URI.create("https://www.example.com/confirm")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { confirmUri } returns uri }
        coEvery { mapper.appendState(session, uri) } returns uri

        val result = mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.Confirm)

        assertEquals(uri, result)
    }

    @Test
    fun `toRedirectUri - Confirm throws when the flow has no confirm page`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { confirmUri } returns null }

        val exception = assertThrows<BusinessException> {
            mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.Confirm)
        }
        assertEquals("flow.confirm.uri.missing", exception.detailsId)
    }

    @Test
    fun `toRedirectUri - SignUp falls back to signInUri when the flow has no sign-up page`() = runTest {
        val signInUri = URI.create("https://www.example.com/sign-in")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> {
            every { signUpUri } returns null
            every { this@mockk.signInUri } returns signInUri
            every { signUpStepUri } answers { callOriginal() }
        }
        coEvery { mapper.appendState(session, signInUri) } returns signInUri

        val result = mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.SignUp)

        assertEquals(signInUri, result)
    }

    @Test
    fun `toRedirectUri - ValidateClaims appends the media query parameter`() = runTest {
        val validateUri = URI.create("https://www.example.com/validate")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { validateClaimsUri } returns validateUri }
        coEvery { mapper.appendState(session, any()) } returnsArgument 1

        val result = mapper.toRedirectUri(
            session, flow, InteractiveFlowStepPage.ValidateClaims(ValidationCodeMedia.EMAIL)
        )

        assertEquals(validateUri.host, result.host)
        assertEquals(validateUri.path, result.path)
        assertEquals("media=email", result.query)
    }

    @Test
    fun `toRedirectUri - ResetPassword maps to the reset page of the flow with state appended`() = runTest {
        val uri = URI.create("https://www.example.com/reset-password")
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> {
            every { resetPassword } returns ResetPasswordPages(
                resetPasswordUri = uri,
                validateUri = URI.create("https://www.example.com/reset-password/validate"),
                chooseUri = URI.create("https://www.example.com/reset-password/choose")
            )
        }
        coEvery { mapper.appendState(session, uri) } returns uri

        val result = mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.ResetPassword)

        assertEquals(uri, result)
    }

    @Test
    fun `toRedirectUri - ResetPassword throws when the flow offers no password reset`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { resetPassword } returns null }

        val exception = assertThrows<BusinessException> {
            mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.ResetPassword)
        }
        assertEquals("flow.password.reset.disabled", exception.detailsId)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `toRedirectUri - Complete for AUTHORIZATION_CODE hands its code to the client without internal state`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
        }
        val authorizationCode = mockk<AuthorizationCode> { every { code } returns "authorizationCode" }
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationCodeManager.fetchCode(session) } returns authorizationCode

        val result = mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Complete)

        assertEquals("https://www.example.com?state=clientState&code=authorizationCode", result.toString())
    }

    @Test
    fun `toRedirectUri - Complete for PLAIN returns to the return URI naming the type of flow and the return state`() =
        runTest {
            val session = mockk<CompletedInteractiveFlowSession> {
                every { handBack } returns plainHandBack
                every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
            }

            val result = mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Complete)

            assertEquals(
                "https://client.example.com/account?sympauthy_flow=mfa_enrollment&sympauthy_return_state=xyz",
                result.toString()
            )
            coVerify(exactly = 0) { authorizationCodeManager.fetchCode(any()) }
        }

    @Test
    fun `toRedirectUri - AlreadyCompleted maps to errorUri with state appended`() = runTest {
        val uri = URI.create("https://www.example.com/error")
        val session = mockk<CompletedInteractiveFlowSession>()
        val flow = mockk<InteractiveFlow> { every { errorUri } returns uri }
        coEvery { mapper.appendState(session, uri) } returns uri

        val result = mapper.toRedirectUri(session, flow, InteractiveFlowStepPage.AlreadyCompleted)

        assertEquals(uri, result)
        coVerify(exactly = 0) { authorizationCodeManager.fetchCode(any()) }
    }

    @Test
    fun `toRedirectUri - Complete throws when the session is not completed`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()

        val exception = assertThrows<BusinessException> {
            mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Complete)
        }
        assertEquals("flow.redirect.unhandled_status", exception.detailsId)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `toRedirectUri - Cancel for AUTHORIZATION_CODE returns the OAuth2 access_denied response without a code`() = runTest {
        val session = mockk<CancelledInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
        }
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2

        val result = mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Cancel)

        assertEquals("https://www.example.com?error=access_denied&state=clientState", result.toString())
        coVerify(exactly = 0) { authorizationCodeManager.fetchCode(any()) }
    }

    @Test
    fun `toRedirectUri - Cancel for PLAIN returns to the return URI saying the flow was cancelled`() = runTest {
        val session = mockk<CancelledInteractiveFlowSession> {
            every { handBack } returns plainHandBack.copy(returnState = null)
            every { flowType } returns InteractiveFlowType.LINK_PROVIDER
        }

        val result = mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Cancel)

        assertEquals(
            "https://client.example.com/account?sympauthy_flow=link_provider" +
                "&sympauthy_flow_error=auth.interactive_flow_session.cancelled",
            result.toString()
        )
    }

    @Test
    fun `getLeaveUriOrNull - Returns a failed PLAIN session to the return URI with the code it failed with`() =
        runTest {
            val session = mockk<FailedInteractiveFlowSession> {
                every { handBack } returns plainHandBack
                every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
                every { errorDetailsId } returns "auth.interactive_flow_session.validate.expired"
                every { statusAtExpiry } returns InteractiveFlowSessionStatus.EXPIRED
            }

            val result = mapper.getLeaveUriOrNull(session)

            assertEquals(
                "https://client.example.com/account?sympauthy_flow=mfa_enrollment" +
                    "&sympauthy_flow_error=auth.interactive_flow_session.validate.expired&sympauthy_return_state=xyz",
                result.toString()
            )
        }

    @Test
    fun `getLeaveUriOrNull - Returns a completed PLAIN session to the return URI without an error`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession> {
            every { handBack } returns plainHandBack.copy(returnState = null)
            every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
        }

        val result = mapper.getLeaveUriOrNull(session)

        assertEquals("https://client.example.com/account?sympauthy_flow=mfa_enrollment", result.toString())
    }

    @Test
    fun `getLeaveUriOrNull - Answers a refused authorization request with the error recorded for it`() = runTest {
        val session = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
            every { statusAtExpiry } returns null
        }
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2.copy(requestError = INVALID_SCOPE)

        val result = mapper.getLeaveUriOrNull(session)

        assertEquals("https://www.example.com?error=invalid_scope&state=clientState", result.toString())
    }

    @Test
    fun `getLeaveUriOrNull - Answers access_denied for an authorization failing once the flow ran`() = runTest {
        val session = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
            every { statusAtExpiry } returns null
        }
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2

        val result = mapper.getLeaveUriOrNull(session)

        assertEquals("https://www.example.com?error=access_denied&state=clientState", result.toString())
    }

    @Test
    fun `getLeaveUriOrNull - Answers an expired authorization that was still running with access_denied`() =
        runTest {
            val session = mockk<FailedInteractiveFlowSession> {
                every { handBack } returns authorizationCodeHandBack
                every { statusAtExpiry } returns InteractiveFlowSessionStatus.EXPIRED
            }
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2.copy(requestError = INVALID_SCOPE)

            val result = mapper.getLeaveUriOrNull(session)

            assertEquals("https://www.example.com?error=access_denied&state=clientState", result.toString())
        }

    @Test
    fun `getLeaveUriOrNull - Answers a session that ended before it expired by how it ended`() = runTest {
        val completedAuthorization = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
            every { statusAtExpiry } returns InteractiveFlowSessionStatus.COMPLETED
        }
        val completedEnrollment = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns plainHandBack.copy(returnState = null)
            every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
            every { statusAtExpiry } returns InteractiveFlowSessionStatus.COMPLETED
        }
        val cancelledEnrollment = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns plainHandBack.copy(returnState = null)
            every { flowType } returns InteractiveFlowType.MFA_ENROLLMENT
            every { statusAtExpiry } returns InteractiveFlowSessionStatus.CANCELLED
        }

        assertNull(mapper.getLeaveUriOrNull(completedAuthorization))
        assertEquals(
            "https://client.example.com/account?sympauthy_flow=mfa_enrollment",
            mapper.getLeaveUriOrNull(completedEnrollment).toString()
        )
        assertEquals(
            "https://client.example.com/account?sympauthy_flow=mfa_enrollment" +
                "&sympauthy_flow_error=auth.interactive_flow_session.cancelled",
            mapper.getLeaveUriOrNull(cancelledEnrollment).toString()
        )
    }

    @Test
    fun `getLeaveUriOrNull - Sends nowhere a running session, a completed authorization or a refused one`() =
        runTest {
            val onGoing = mockk<OnGoingInteractiveFlowSession> { every { handBack } returns plainHandBack }
            val completedAuthorization = mockk<CompletedInteractiveFlowSession> {
                every { handBack } returns authorizationCodeHandBack
            }
            val refusedAuthorization = mockk<FailedInteractiveFlowSession> { every { handBack } returns null }

            assertNull(mapper.getLeaveUriOrNull(onGoing))
            assertNull(mapper.getLeaveUriOrNull(completedAuthorization))
            assertNull(mapper.getLeaveUriOrNull(refusedAuthorization))
        }

    @Test
    fun `getBackUri - Links to the back endpoint naming the step, with the state the request carried`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()

        val result = urlsMapper().getBackUri(session, "incomingState", InteractiveFlowStep.TOTP_CHALLENGE)

        assertEquals(
            "https://auth.example.com/api/v1/flow/back?page=totp_challenge&state=incomingState",
            result.toString()
        )
        coVerify(exactly = 0) { sessionManager.encodeState(any()) }
    }

    @Test
    fun `getBackUri - Signs a state where the request carried none`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { sessionManager.encodeState(session) } returns "encodedState"

        val result = urlsMapper().getBackUri(session, null, InteractiveFlowStep.CLAIMS)

        assertEquals("https://auth.example.com/api/v1/flow/back?page=claims&state=encodedState", result.toString())
    }

    @Test
    fun `getCancelUriOrNull - Links to the cancel endpoint with the state the request carried`() = runTest {
        val session = mockk<FailedInteractiveFlowSession> {
            every { handBack } returns authorizationCodeHandBack
            every { statusAtExpiry } returns null
        }

        val result = urlsMapper().getCancelUriOrNull(session, "incomingState")

        assertEquals("https://auth.example.com/api/v1/flow/cancel?state=incomingState", result.toString())
        coVerify(exactly = 0) { sessionManager.encodeState(any()) }
    }

    @Test
    fun `getCancelUriOrNull - Signs a state where the request carried none`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession> { every { handBack } returns plainHandBack }
        coEvery { sessionManager.encodeState(session) } returns "encodedState"

        val result = urlsMapper().getCancelUriOrNull(session, null)

        assertEquals("https://auth.example.com/api/v1/flow/cancel?state=encodedState", result.toString())
    }

    @Test
    fun `getCancelUriOrNull - Offers no way out of a completed authorization or a session without hand-back`() =
        runTest {
            val completedAuthorization = mockk<CompletedInteractiveFlowSession> {
                every { handBack } returns authorizationCodeHandBack
            }
            val expiredCompletedAuthorization = mockk<FailedInteractiveFlowSession> {
                every { handBack } returns authorizationCodeHandBack
                every { statusAtExpiry } returns InteractiveFlowSessionStatus.COMPLETED
            }
            val refusedAuthorization = mockk<FailedInteractiveFlowSession> { every { handBack } returns null }

            assertNull(urlsMapper().getCancelUriOrNull(completedAuthorization, "state"))
            assertNull(urlsMapper().getCancelUriOrNull(expiredCompletedAuthorization, "state"))
            assertNull(urlsMapper().getCancelUriOrNull(refusedAuthorization, "state"))
        }

    @Test
    fun `toRedirectUri - Cancel throws when the session is not cancelled`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()

        val exception = assertThrows<BusinessException> {
            mapper.toRedirectUri(session, mockk(), InteractiveFlowStepPage.Cancel)
        }
        assertEquals("flow.redirect.unhandled_status", exception.detailsId)
    }

    @Test
    fun `appendState - Encodes the state and adds it as a query param`() = runTest {
        val uri = URI.create("https://www.example.com")
        val session = mockk<InteractiveFlowSession>()
        coEvery { sessionManager.encodeState(session) } returns "encodedState"

        val result = mapper.appendState(session, uri)

        assertEquals("https://www.example.com?state=encodedState", result.toString())
    }
}
