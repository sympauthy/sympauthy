package com.sympauthy.api

import com.sympauthy.api.error.LocalizedExceptionHandler
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.flow.AuthorizationFlowManager
import com.sympauthy.business.flow.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.FailedInteractiveFlowSession
import com.sympauthy.business.flow.FailedVerifyEncodedStateResult
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowBackManager
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowHandBack
import com.sympauthy.business.flow.InteractiveFlowRedirectType
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionManager
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowStepResult
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedBack
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.SuccessVerifyEncodedStateResult
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.platform.database.UnstorableTextException
import com.sympauthy.platform.exception.platformExceptionOf
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.RefusedCallException
import com.sympauthy.platform.telemetry.CustomSpanTracer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.fail
import java.net.URI
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveAuthFlowSessionControllerUtilTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var authorizationFlowManager: AuthorizationFlowManager

    @MockK
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var pageUriMapper: InteractiveFlowStepPageUriMapper

    @MockK(relaxed = true)
    lateinit var userSecurityContextManager: UserSecurityContextManager

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @MockK(relaxUnitFun = true)
    lateinit var exceptionHandler: LocalizedExceptionHandler

    @MockK
    lateinit var backManager: InteractiveFlowBackManager

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @InjectMockKs
    lateinit var util: InteractiveAuthFlowSessionControllerUtil

    private val concurrentModification = CONCURRENT_MODIFICATION_DETAILS_ID

    private fun ongoing(sessionId: UUID) = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { expired } returns false
    }

    /** Expired but still ongoing: the shape the cleaner collects, and the one the guard turns on. */
    private fun expiredOngoing() = mockk<OnGoingInteractiveFlowSession> {
        every { expired } returns true
    }

    private val observed = observedRequestOf()

    private val plainHandBack = InteractiveFlowHandBack(
        uri = URI.create("https://client.example.com/account"),
        type = InteractiveFlowRedirectType.PLAIN
    )

    @Test
    fun `fetchSessionAndObserveRequest - Record where the request that resolved the session came from`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = ongoing(sessionId)
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)

        assertSame(session, util.fetchSessionAndObserveRequest("encoded-state", observed))

        coVerify { userSecurityContextManager.observe(sessionId, observed) }
    }

    /**
     * Completing a flow folds its proven place into the person's record and consumes every row it held,
     * and the state outlives the flow — a replay must not re-open one.
     */
    @Test
    fun `fetchSessionAndObserveRequest - Record nothing against a session that has reached its end`() =
        runTest {
            val session = mockk<CompletedInteractiveFlowSession>()
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)

            assertSame(session, util.fetchSessionAndObserveRequest("encoded-state", observed))

            coVerify(exactly = 0) { userSecurityContextManager.observe(any(), any()) }
        }

    /** The cleaner deletes an expired session and its places in one transaction; a row landing between
     * the two fails the delete's foreign key and rolls the whole collection back. */
    @Test
    fun `fetchSessionAndObserveRequest - Record nothing against a session the cleaner is entitled to`() =
        runTest {
            val session = expiredOngoing()
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)

            util.fetchSessionAndObserveRequest("encoded-state", observed)

            coVerify(exactly = 0) { userSecurityContextManager.observe(any(), any()) }
        }

    @Test
    fun `fetchSessionAndObserveRequest - Record nothing where the state named no session`() = runTest {
        coEvery { sessionManager.verifyEncodedInternalState("forged-state") } returns
            FailedVerifyEncodedStateResult("flow.state.invalid")

        assertThrows<LocalizedHttpException> { util.fetchSessionAndObserveRequest("forged-state", observed) }

        coVerify(exactly = 0) { userSecurityContextManager.observe(any(), any()) }
    }

    @Test
    fun `observeStartedSession - Record where the session a controller just created was started from`() =
        runTest {
            val sessionId = UUID.randomUUID()
            val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }

            util.observeStartedSession(session, observed)

            coVerify { userSecurityContextManager.observe(sessionId, observed) }
        }

    /** A promotion finding an identifier taken refuses the completion, which the step's work left to here. */
    @Test
    fun `fetchOnGoingSessionThenUpdateAndRedirect - Fail the session where completing it is refused`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val updated = mockk<OnGoingInteractiveFlowSession>()
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val refusal = businessExceptionOf("user.promote.identifier_taken")
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns confirmStep(session)
            coEvery { engine.advance(updated) } throws refusal
            coEvery { sessionManager.markAsFailedIfNotRecoverable(updated, refusal) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.CONFIRM,
                update = { _, _, _ -> updated },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
        }

    @Test
    fun `fetchOnGoingSessionThenUpdateAndRedirect - Fail the session where a mechanism it rests on fails`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val failure = platformExceptionOf("lock.second")
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns confirmStep(session)
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, failure) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.CONFIRM,
                update = { _, _, _ -> throw failure },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect - Hand the update where the session stands`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/mfa?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val updated = mockk<OnGoingInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val current = InteractiveFlowCurrentStep(
                InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, session
            )
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns current
            coEvery { engine.advance(updated) } returns
                InteractiveFlowStepResult(updated, InteractiveFlowStepPage.MfaSelectionForChallenge)
            coEvery {
                pageUriMapper.toRedirectUri(updated, flow, InteractiveFlowStepPage.MfaSelectionForChallenge)
            } returns stepUri

            val result = util.fetchOnGoingSessionWithCurrentStepThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                update = { _, _, handed -> updated.also { assertSame(current, handed) } },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
            coVerify(exactly = 1) { engine.currentStepOrNull(any()) }
        }

    @Test
    fun `fetchOnGoingSessionThenRunAndRedirect - Fail the session where its step cannot be read`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val failure = businessExceptionOf("flow.step.unsupported", "step" to "SIGN_IN")
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } throws failure
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, failure) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionThenRunAndRedirect<Unit, URI>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.SIGN_IN,
                run = { _, _, _ -> fail("Ran without knowing where the session stands") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenUpdateAndRedirect - Fail the session where its user cannot be read`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val failure = internalBusinessExceptionOf(
                "mapper.user.invalid_property",
                IllegalArgumentException("No enum constant UserStatus.FOO"),
                "property" to "status"
            )
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns totpChallengeStep(session)
            coEvery { sessionManager.getUser(session) } throws failure
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, failure) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionWithUserThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                update = { _, _, _ -> fail("Updated a session whose user could not be read") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
            verify { exceptionHandler.record(failure, failure) }
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenUpdateAndRedirect - Redirect off its step, updating nothing`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns signInStep(session)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(session, SIGN_IN_ANY_ACCOUNT)
            coEvery {
                pageUriMapper.toRedirectUri(session, flow, SIGN_IN_ANY_ACCOUNT)
            } returns stepUri

            val result = util.fetchOnGoingSessionWithUserThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                update = { _, _, _ -> fail("Updated a session standing on another step") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunAndRedirect - Fail the session where its user cannot be read`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val failure = internalBusinessExceptionOf(
                "mapper.user.invalid_property",
                IllegalArgumentException("No enum constant UserStatus.FOO"),
                "property" to "status"
            )
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns totpChallengeStep(session)
            coEvery { sessionManager.getUser(session) } throws failure
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, failure) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionWithUserThenRunAndRedirect<Unit, URI>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                run = { _, _, _, _ -> fail("Ran a step whose user could not be read") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
            verify { exceptionHandler.record(failure, failure) }
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunAndRedirect - Redirect off its step, running nothing`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns signInStep(session)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(session, SIGN_IN_ANY_ACCOUNT)
            coEvery {
                pageUriMapper.toRedirectUri(session, flow, SIGN_IN_ANY_ACCOUNT)
            } returns stepUri

            val result = util.fetchOnGoingSessionWithUserThenRunAndRedirect<Unit, URI>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                run = { _, _, _, _ -> fail("Ran a step standing on another step") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
        }

    @Test
    fun `fetchOnGoingSessionThenUpdateAndRedirect - Move on a session standing on no step, updating nothing`() =
        runTest {
            val handBackUri = URI.create("https://client.example.com/callback?code=code")
            val session = ongoingInFlow(UUID.randomUUID())
            val completed = mockk<CompletedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns null
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(completed, InteractiveFlowStepPage.Complete)
            coEvery { pageUriMapper.toRedirectUri(completed, flow, InteractiveFlowStepPage.Complete) } returns
                handBackUri

            val result = util.fetchOnGoingSessionThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.CONFIRM,
                update = { _, _, _ -> fail("Updated a session standing on no step") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(handBackUri, result)
        }

    @Test
    fun `fetchOnGoingSessionThenRunAndRedirect - Run a route served beside the step the session stands on`() =
        runTest {
            val session = ongoingInFlow(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            val current = InteractiveFlowCurrentStep(
                InteractiveFlowStep.CLAIMS_VALIDATION,
                InteractiveFlowStepPage.ValidateClaims(null),
                session
            )
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns current

            val result = util.fetchOnGoingSessionThenRunAndRedirect<String, String>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.CLAIMS,
                run = { _, _, handed -> "claims".also { assertSame(current, handed) } },
                mapRedirectUriToResource = { fail("Redirected a route served beside the step") },
                mapResultToResource = { it }
            )

            assertEquals("claims", result)
            coVerify(exactly = 1) { engine.currentStepOrNull(any()) }
        }

    /** The enrollment's follow-up is walked before any request persisted it, so only the walked session holds it. */
    @Test
    fun `fetchOnGoingSessionThenRunAndRedirect - Run the route on the session the step was read from`() =
        runTest {
            val session = ongoingInFlow(UUID.randomUUID())
            val walked = mockk<OnGoingInteractiveFlowSession> {
                every { steps } returns listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.MFA_ENROLLMENT)
                every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
            }
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            every { mfaManager.getUsableMethodTypes(any()) } returns listOf(MfaMethodType.TOTP)
            coEvery { engine.currentStepOrNull(session) } returns InteractiveFlowCurrentStep(
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStepPage.MfaSelectionForEnrollment,
                walked
            )

            val result = util.fetchOnGoingSessionThenRunAndRedirect<String, String>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_ENROLLMENT,
                run = { handed, _, _ -> "totp".also { assertSame(walked, handed) } },
                mapRedirectUriToResource = { fail("Redirected a route served beside the step") },
                mapResultToResource = { it }
            )

            assertEquals("totp", result)
        }

    @Test
    fun `fetchOnGoingSessionThenUpdateAndRedirect - Apply the update to the session the step was read from`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/claims?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val walked = mockk<OnGoingInteractiveFlowSession>()
            val updated = mockk<OnGoingInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns totpChallengeStep(walked)
            coEvery { engine.advance(updated) } returns
                InteractiveFlowStepResult(updated, InteractiveFlowStepPage.CollectClaims)
            coEvery { pageUriMapper.toRedirectUri(updated, flow, InteractiveFlowStepPage.CollectClaims) } returns
                stepUri

            val result = util.fetchOnGoingSessionThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                update = { handed, _, _ -> updated.also { assertSame(walked, handed) } },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunOrRedirect - Run a route served beside the step, handing the step read`() =
        runTest {
            val session = ongoingInFlow(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            val user = mockk<User>()
            val current = InteractiveFlowCurrentStep(
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStepPage.MfaSelectionForChallenge,
                session
            )
            stubFlowOf(session, flow)
            every { mfaManager.getUsableMethodTypes(any()) } returns listOf(MfaMethodType.TOTP)
            coEvery { engine.currentStepOrNull(session) } returns current
            coEvery { sessionManager.getUser(session) } returns user

            val result = util.fetchOnGoingSessionWithUserThenRunOrRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                run = { _, _, handedUser, handed ->
                    "totp".also {
                        assertSame(user, handedUser)
                        assertSame(current, handed)
                    }
                },
                mapRedirectUriToResource = { fail("Redirected a route served beside the step") }
            )

            assertEquals("totp", result)
            coVerify(exactly = 1) { engine.currentStepOrNull(any()) }
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunOrRedirect - Redirect off its step without reading the user`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/claims?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns
                InteractiveFlowCurrentStep(InteractiveFlowStep.CLAIMS, InteractiveFlowStepPage.CollectClaims, session)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(session, InteractiveFlowStepPage.CollectClaims)
            coEvery { pageUriMapper.toRedirectUri(session, flow, InteractiveFlowStepPage.CollectClaims) } returns
                stepUri

            val result = util.fetchOnGoingSessionWithUserThenRunOrRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_ENROLLMENT,
                run = { _, _, _, _ -> fail("Ran a step standing on another step") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunOrRedirect - Refuse a session that has ended`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession> { every { flowId } returns "flow-id" }
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)
        every { authorizationFlowManager.findInteractiveFlowById("flow-id") } returns mockk()

        val exception = assertThrows<LocalizedHttpException> {
            util.fetchOnGoingSessionWithUserThenRunOrRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.TOTP_CHALLENGE,
                run = { _, _, _, _ -> fail("Ran a session that has ended") },
                mapRedirectUriToResource = { fail("Redirected a session that has ended") }
            )
        }

        assertEquals("ctrl.flow.not_ongoing", exception.detailsId)
    }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunOrMoveOn - Fail the session the run refuses, answering its error page`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val refusal = businessExceptionOf("flow.mfa.no_method_for_browser")
            stubFlowOf(session, flow)
            every { mfaManager.getUsableMethodTypes(any()) } returns emptyList()
            coEvery { engine.currentStepOrNull(session) } returns mfaChallengeStep(session)
            coEvery { sessionManager.getUser(session) } returns mockk()
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, refusal) } returns failed
            coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)
            coEvery { pageUriMapper.toRedirectUri(failed, flow, InteractiveFlowStepPage.Error) } returns errorUri

            val result = util.fetchOnGoingSessionWithUserThenRunOrMoveOn<URI>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.MFA_CHALLENGE,
                run = { _, _, _, _ -> throw refusal },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
        }

    @Test
    fun `fetchOnGoingSessionWithUserThenRunOrMoveOn - Redirect from the session the run moved on, read afresh`() =
        runTest {
            val stepUri = URI.create("https://flow.example.com/claims?state=encoded-state")
            val sessionId = UUID.randomUUID()
            val session = ongoingInFlow(sessionId)
            val movedOn = mockk<OnGoingInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            every { mfaManager.getUsableMethodTypes(any()) } returns emptyList()
            coEvery { engine.currentStepOrNull(session) } returns mfaChallengeStep(session)
            coEvery { sessionManager.getUser(session) } returns mockk()
            coEvery { sessionManager.fetchByIdOrNull(sessionId) } returns movedOn
            coEvery { engine.advance(movedOn) } returns
                InteractiveFlowStepResult(movedOn, InteractiveFlowStepPage.CollectClaims)
            coEvery { pageUriMapper.toRedirectUri(movedOn, flow, InteractiveFlowStepPage.CollectClaims) } returns
                stepUri

            val result = util.fetchOnGoingSessionWithUserThenRunOrMoveOn<URI>(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.MFA_CHALLENGE,
                run = { _, _, _, _ -> null },
                mapRedirectUriToResource = { it }
            )

            assertEquals(stepUri, result)
        }

    @Test
    fun `fetchOnGoingSessionThenRun - Answer off its step without running`() = runTest {
        val session = ongoingInFlow(UUID.randomUUID())
        stubFlowOf(session, mockk())
        coEvery { engine.currentStepOrNull(session) } returns signInStep(session)

        val result = util.fetchOnGoingSessionThenRun(
            state = "encoded-state",
            observedRequest = observed,
            route = InteractiveFlowRoute.PASSWORD_RESET_VALIDATION,
            run = { _, _ -> fail("Ran a step standing on another step") },
            mapOffStepToResource = { _, _ -> "resent nothing" }
        )

        assertEquals("resent nothing", result)
    }

    @Test
    fun `fetchOnGoingSessionThenRun - Fail the session where its step cannot be read, answering off its step`() =
        runTest {
            val session = ongoingInFlow(UUID.randomUUID())
            val failed = mockk<FailedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            val failure = businessExceptionOf("flow.step.unsupported", "step" to "SIGN_IN")
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } throws failure
            coEvery { sessionManager.markAsFailedIfNotRecoverable(session, failure) } returns failed

            val result = util.fetchOnGoingSessionThenRun(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.PASSWORD_RESET_VALIDATION,
                run = { _, _ -> fail("Ran without knowing where the session stands") },
                mapOffStepToResource = { answered, answeredFlow ->
                    assertSame(flow, answeredFlow)
                    answered
                }
            )

            assertSame(failed, result)
        }

    @Test
    fun `fetchOnGoingSessionThenUpdateAndRedirect - Route a lost completion by where the winner left it`() =
        runTest {
            val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
            val session = ongoingInFlow(UUID.randomUUID())
            val updated = mockk<OnGoingInteractiveFlowSession> { every { id } returns UUID.randomUUID() }
            val completed = mockk<CompletedInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.currentStepOrNull(session) } returns confirmStep(session)
            coEvery { engine.advance(updated) } throws businessExceptionOf(concurrentModification)
            coEvery { sessionManager.fetchByIdOrNull(updated.id) } returns completed
            coEvery { engine.advance(completed) } returns
                InteractiveFlowStepResult(completed, InteractiveFlowStepPage.AlreadyCompleted)
            coEvery {
                pageUriMapper.toRedirectUri(completed, flow, InteractiveFlowStepPage.AlreadyCompleted)
            } returns errorUri

            val result = util.fetchOnGoingSessionThenUpdateAndRedirect(
                state = "encoded-state",
                observedRequest = observed,
                route = InteractiveFlowRoute.CONFIRM,
                update = { _, _, _ -> updated },
                mapRedirectUriToResource = { it }
            )

            assertEquals(errorUri, result)
            coVerify(exactly = 0) { sessionManager.markAsFailedIfNotRecoverable(any(), any()) }
        }

    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Answer a failed session with the values of its failure`() =
        runTest {
            val session = failedSession(errorValues = mapOf("expirationDate" to "2026-08-31T10:00"))
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(session, InteractiveFlowStepPage.Error)

            val (result, answeredSession) = answerErrorPageWithSession()

            assertEquals("auth.interactive_flow_session.validate.expired", result.detailsId)
            assertEquals("description.oauth2.expired", result.descriptionId)
            assertEquals(mapOf("expirationDate" to "2026-08-31T10:00"), result.values)
            assertSame(session, answeredSession)
        }

    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Answer a state that verifies to no session with its refusal`() =
        runTest {
            val sessionId = UUID.randomUUID().toString()
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                FailedVerifyEncodedStateResult(
                    detailsId = "auth.interactive_flow_session.validate.missing_session",
                    descriptionId = "description.oauth2.expired",
                    values = mapOf("sessionId" to sessionId)
                )

            val (result, answeredSession) = answerErrorPageWithSession()

            assertEquals("auth.interactive_flow_session.validate.missing_session", result.detailsId)
            assertEquals(mapOf("sessionId" to sessionId), result.values)
            assertNull(answeredSession)
            coVerify(exactly = 0) { userSecurityContextManager.observe(any(), any()) }
        }

    /** The step leads to the error page, so a redirect would send the browser back to the page asking. */
    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Answer a session already handed off with that failure`() =
        runTest {
            val session = mockk<CompletedInteractiveFlowSession>()
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(session, InteractiveFlowStepPage.AlreadyCompleted)

            val result = answerErrorPage()

            assertEquals("auth.interactive_flow_session.already_completed", result.detailsId)
            assertEquals("description.auth.interactive_flow_session.already_completed", result.descriptionId)
            coVerify(exactly = 0) { pageUriMapper.toRedirectUri(any(), any(), any()) }
            // Telling a session it is over needs no flow, so one no longer configured does not stop it.
            verify(exactly = 0) { authorizationFlowManager.findInteractiveFlowById(any()) }
        }

    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Record and redirect an ongoing session`() =
        runTest {
            val redirectUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")
            val sessionId = UUID.randomUUID()
            val session = ongoingInFlow(sessionId)
            val steppedSession = mockk<OnGoingInteractiveFlowSession>()
            val flow = mockk<InteractiveFlow>()
            stubFlowOf(session, flow)
            coEvery { engine.advance(session) } returns
                InteractiveFlowStepResult(steppedSession, SIGN_IN_ANY_ACCOUNT)
            coEvery {
                pageUriMapper.toRedirectUri(steppedSession, flow, SIGN_IN_ANY_ACCOUNT)
            } returns
                redirectUri

            val result = util.fetchSessionThenAnswerFailureOrRedirect(
                state = "encoded-state",
                observedRequest = observed,
                mapFailureToResource = { failure, _ -> fail("Answered a failure: ${failure.detailsId}") },
                mapRedirectUriToResource = { it }
            )

            assertEquals(redirectUri, result)
            coVerify { userSecurityContextManager.observe(sessionId, observed) }
        }

    /** The other entry points send such a session to the default flow's error page, which is this one. */
    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Fail a session whose flow is no longer configured`() = runTest {
        val session = ongoingInFlow(UUID.randomUUID())
        val invalidFlow = businessExceptionOf("flow.web.invalid_flow")
        val failed = failedSession(errorDetailsId = "flow.web.invalid_flow", errorDescriptionId = null)
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)
        every { authorizationFlowManager.findInteractiveFlowById("flow-id") } throws invalidFlow
        coEvery { sessionManager.markAsFailedIfNotRecoverable(session, invalidFlow) } returns failed
        coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)

        val result = answerErrorPage()

        assertEquals("flow.web.invalid_flow", result.detailsId)
        coVerify(exactly = 0) { engine.advance(session) }
    }

    @Test
    fun `fetchSessionThenAnswerFailureOrRedirect - Fail the session where completing it is refused`() = runTest {
        val session = ongoingInFlow(UUID.randomUUID())
        val refusal = businessExceptionOf("user.promote.identifier_taken")
        val failed = failedSession(errorDetailsId = "user.promote.identifier_taken", errorDescriptionId = null)
        stubFlowOf(session, mockk())
        coEvery { engine.advance(session) } throws refusal
        coEvery { sessionManager.markAsFailedIfNotRecoverable(session, refusal) } returns failed
        coEvery { engine.advance(failed) } returns InteractiveFlowStepResult(failed, InteractiveFlowStepPage.Error)

        val result = answerErrorPage()

        assertEquals("user.promote.identifier_taken", result.detailsId)
        coVerify(exactly = 0) { pageUriMapper.toRedirectUri(any(), any(), any()) }
    }

    /** Ask for the error page of the session `encoded-state` names, failing on a redirect. */
    private suspend fun answerErrorPage(): BusinessException = answerErrorPageWithSession().first

    @Test
    fun `getBackUrlOrNull - Link back from the page where the session stands, offering it`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val current =
            InteractiveFlowCurrentStep(InteractiveFlowStep.CLAIMS, InteractiveFlowStepPage.CollectClaims, session)
        val backUri = URI.create("https://auth.example.com/api/v1/flow/back?page=claims&state=state")
        coEvery { backManager.prepareBack(session, current, InteractiveFlowStep.CLAIMS) } returns
            PreparedBack.Undo(PreparedUndo.Apply { it })
        coEvery { pageUriMapper.getBackUri(session, "state", InteractiveFlowStep.CLAIMS) } returns backUri

        assertEquals(
            backUri.toString(),
            util.getBackUrlOrNull(session, current, "state", InteractiveFlowStep.CLAIMS)
        )
    }

    @Test
    fun `getBackUrlOrNull - Link back from a page served beside the step the session stands on`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val current = InteractiveFlowCurrentStep(
            InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStepPage.MfaSelectionForChallenge, session
        )
        val backUri = URI.create("https://auth.example.com/api/v1/flow/back?page=totp_challenge&state=state")
        coEvery { backManager.prepareBack(session, current, InteractiveFlowStep.TOTP_CHALLENGE) } returns
            PreparedBack.Stay
        coEvery { pageUriMapper.getBackUri(session, "state", InteractiveFlowStep.TOTP_CHALLENGE) } returns backUri

        assertEquals(
            backUri.toString(),
            util.getBackUrlOrNull(session, current, "state", InteractiveFlowStep.TOTP_CHALLENGE)
        )
    }

    @Test
    fun `getBackUrlOrNull - Link nowhere where the page offers no back`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        coEvery { backManager.prepareBack(session, null, InteractiveFlowStep.CLAIMS) } returns PreparedBack.None

        assertNull(util.getBackUrlOrNull(session, null, "state", InteractiveFlowStep.CLAIMS))
        coVerify(exactly = 0) { pageUriMapper.getBackUri(any(), any(), any()) }
    }

    @Test
    fun `fetchSessionThenLeave - Cancel a running session and send the end-user where leaving it leads`() =
        runTest {
            val session = ongoing(UUID.randomUUID())
            val cancelled = mockk<CancelledInteractiveFlowSession>()
            val leaveUri = URI.create("https://client.example.com/account?sympauthy_flow=mfa_enrollment")
            every { session.handBack } returns plainHandBack
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)
            coEvery { sessionManager.markAsCancelled(session) } returns cancelled
            coEvery { pageUriMapper.getLeaveUriOrNull(cancelled) } returns leaveUri

            assertEquals(leaveUri, util.fetchSessionThenLeave("encoded-state", observed))
        }

    @Test
    fun `fetchSessionThenLeave - Leave a session that has ended as it is`() = runTest {
        val session = failedSession()
        val leaveUri = URI.create("https://client.example.com/callback?error=access_denied")
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)
        coEvery { pageUriMapper.getLeaveUriOrNull(session) } returns leaveUri

        assertEquals(leaveUri, util.fetchSessionThenLeave("encoded-state", observed))

        coVerify(exactly = 0) { sessionManager.markAsCancelled(any()) }
    }

    @Test
    fun `fetchSessionThenLeave - Send the end-user where a session with no way out stands`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession> { every { flowId } returns "flow-id" }
        val flow = mockk<InteractiveFlow>()
        val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)
        coEvery { pageUriMapper.getLeaveUriOrNull(session) } returns null
        coEvery { authorizationFlowManager.findInteractiveFlowById("flow-id") } returns flow
        coEvery { engine.advance(session) } returns
            InteractiveFlowStepResult(session, InteractiveFlowStepPage.AlreadyCompleted)
        coEvery {
            pageUriMapper.toRedirectUri(session, flow, InteractiveFlowStepPage.AlreadyCompleted)
        } returns errorUri

        assertEquals(errorUri, util.fetchSessionThenLeave("encoded-state", observed))
    }

    @Test
    fun `fetchSessionThenLeave - Show the step a running session with nowhere to go stands on, advancing nothing`() =
        runTest {
            val session = ongoing(UUID.randomUUID())
            val flow = mockk<InteractiveFlow>()
            val stepUri = URI.create("https://flow.example.com/sign-in?state=encoded-state")
            every { session.handBack } returns null
            every { session.flowId } returns "flow-id"
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)
            coEvery { pageUriMapper.getLeaveUriOrNull(session) } returns null
            coEvery { authorizationFlowManager.findInteractiveFlowById("flow-id") } returns flow
            coEvery { engine.currentStepOrNull(session) } returns
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, session
                )
            coEvery {
                pageUriMapper.toRedirectUri(session, flow, SIGN_IN_ANY_ACCOUNT)
            } returns stepUri

            assertEquals(stepUri, util.fetchSessionThenLeave("encoded-state", observed))

            coVerify(exactly = 0) { sessionManager.markAsCancelled(any()) }
            coVerify(exactly = 0) { engine.advance(any()) }
        }

    @Test
    fun `fetchSessionThenLeave - Carry a state resolving to no session to the error page`() = runTest {
        val flow = mockk<InteractiveFlow>()
        val errorUri = URI.create("https://flow.example.com/error?state=encoded-state")
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            FailedVerifyEncodedStateResult(detailsId = "auth.interactive_flow_session.validate.wrong_signature")
        coEvery { authorizationFlowManager.getDefaultInteractiveFlow() } returns flow
        every { pageUriMapper.getErrorUri("encoded-state", flow) } returns errorUri

        assertEquals(errorUri, util.fetchSessionThenLeave("encoded-state", observed))
    }

    /** Ask for the error page as [answerErrorPage] does, keeping the session the failure was answered for. */
    private suspend fun answerErrorPageWithSession(): Pair<BusinessException, InteractiveFlowSession?> =
        util.fetchSessionThenAnswerFailureOrRedirect(
            state = "encoded-state",
            observedRequest = observed,
            mapFailureToResource = { failure, session -> failure to session },
            mapRedirectUriToResource = { fail("Redirected to $it") }
        )

    @Test
    fun `fetchSessionOrNull - Answer a running session after recording the request, without advancing it`() =
        runTest {
            val sessionId = UUID.randomUUID()
            val session = ongoingInFlow(sessionId)
            coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
                SuccessVerifyEncodedStateResult(session)

            assertSame(session, util.fetchSessionOrNull("encoded-state", observed))
            coVerify { userSecurityContextManager.observe(sessionId, observed) }
            coVerify(exactly = 0) { engine.advance(any()) }
        }

    @Test
    fun `fetchSessionOrNull - Answer a session that has failed as it is`() = runTest {
        val session = failedSession()
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)

        assertSame(session, util.fetchSessionOrNull("encoded-state", observed))
        coVerify(exactly = 0) { engine.advance(any()) }
        coVerify(exactly = 0) { sessionManager.markAsFailedIfNotRecoverable(any(), any()) }
    }

    @Test
    fun `fetchSessionOrNull - Answer null where the state verifies to no session`() = runTest {
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            FailedVerifyEncodedStateResult(
                detailsId = "auth.interactive_flow_session.validate.missing_session",
                descriptionId = "description.oauth2.expired"
            )

        assertNull(util.fetchSessionOrNull("encoded-state", observed))
        coVerify(exactly = 0) { userSecurityContextManager.observe(any(), any()) }
    }

    private fun failedSession(
        errorDetailsId: String = "auth.interactive_flow_session.validate.expired",
        errorDescriptionId: String? = "description.oauth2.expired",
        errorValues: Map<String, String>? = null
    ) = FailedInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.SIGN_IN),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.of(2026, 8, 31, 10, 0),
        startedBy = null,
        passkeyUsable = null,
        handBack = null,
        errorDetailsId = errorDetailsId,
        errorDescriptionId = errorDescriptionId,
        errorValues = errorValues,
        errorDate = LocalDateTime.of(2026, 8, 31, 10, 0),
    )

    private fun ongoingInFlow(sessionId: UUID) = mockk<OnGoingInteractiveFlowSession> {
        every { id } returns sessionId
        every { expired } returns false
        every { flowId } returns "flow-id"
    }

    private fun confirmStep(session: OnGoingInteractiveFlowSession) =
        InteractiveFlowCurrentStep(InteractiveFlowStep.CONFIRM, InteractiveFlowStepPage.Confirm, session)

    private fun signInStep(session: OnGoingInteractiveFlowSession) =
        InteractiveFlowCurrentStep(InteractiveFlowStep.SIGN_IN, SIGN_IN_ANY_ACCOUNT, session)

    private fun mfaChallengeStep(session: OnGoingInteractiveFlowSession) = InteractiveFlowCurrentStep(
        InteractiveFlowStep.MFA_CHALLENGE,
        InteractiveFlowStepPage.MfaSelectionForChallenge,
        session
    )

    private fun totpChallengeStep(session: OnGoingInteractiveFlowSession) = InteractiveFlowCurrentStep(
        InteractiveFlowStep.TOTP_CHALLENGE,
        InteractiveFlowStepPage.MfaTotpChallenge,
        session
    )

    private fun stubFlowOf(session: OnGoingInteractiveFlowSession, flow: InteractiveFlow) {
        coEvery { sessionManager.verifyEncodedInternalState("encoded-state") } returns
            SuccessVerifyEncodedStateResult(session)
        every { authorizationFlowManager.findInteractiveFlowById("flow-id") } returns flow
    }

    @Test
    fun `handleException - Return the session unchanged when there is no exception`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()

        assertSame(session, util.handleException(session, null))
    }

    @Test
    fun `handleException - Rethrow a recoverable exception`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val error = recoverableBusinessExceptionOf("some.detail", "some.description")

        val thrown = assertThrows<BusinessException> { util.handleException(session, error) }
        assertSame(error, thrown)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `handleException - Route a concurrent conflict by the current terminal session instead of failing it`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        val completed = mockk<CompletedInteractiveFlowSession>()
        coEvery { sessionManager.fetchByIdOrNull(sessionId) } returns completed

        val result = util.handleException(session, businessExceptionOf(concurrentModification))

        // The concurrent winner completed the shared session, so this request is routed by that completed
        // session, never failed.
        assertSame(completed, result)
        coVerify(exactly = 0) { sessionManager.markAsFailedIfNotRecoverable(any(), any()) }
    }

    @Test
    fun `handleException - Rethrow a failure the database's breaker caused, leaving the session where it stands`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            val refusal = RefusedCallException(Condition.Database, Duration.ofSeconds(10))
            val error = internalBusinessExceptionOf("manager.failed", refusal)

            val thrown = assertThrows<BusinessException> { util.handleException(session, error) }

            assertSame(error, thrown)
            coVerify(exactly = 0) { sessionManager.markAsFailedIfNotRecoverable(any(), any()) }
        }

    @Test
    fun `handleException - Rethrow a failure a text the database cannot store caused, leaving the session`() =
        runTest {
            val session = mockk<OnGoingInteractiveFlowSession>()
            val error = internalBusinessExceptionOf("manager.failed", UnstorableTextException())

            val thrown = assertThrows<BusinessException> { util.handleException(session, error) }

            assertSame(error, thrown)
            coVerify(exactly = 0) { sessionManager.markAsFailedIfNotRecoverable(any(), any()) }
        }

    @Test
    fun `handleException - Fail the session when the concurrent conflict is still ongoing`() = runTest {
        val sessionId = UUID.randomUUID()
        val session = mockk<OnGoingInteractiveFlowSession> { every { id } returns sessionId }
        val stillOngoing = mockk<OnGoingInteractiveFlowSession>()
        val failed = mockk<FailedInteractiveFlowSession>()
        val error = businessExceptionOf(concurrentModification)
        coEvery { sessionManager.fetchByIdOrNull(sessionId) } returns stillOngoing
        coEvery { sessionManager.markAsFailedIfNotRecoverable(session, error) } returns failed

        val result = util.handleException(session, error)

        assertSame(failed, result)
    }

    @Test
    fun `handleException - Fail the session for a genuine non-recoverable error without re-fetching`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val failed = mockk<FailedInteractiveFlowSession>()
        val error = businessExceptionOf("flow.some.fatal")
        coEvery { sessionManager.markAsFailedIfNotRecoverable(session, error) } returns failed

        val result = util.handleException(session, error)

        assertSame(failed, result)
        coVerify(exactly = 0) { sessionManager.fetchByIdOrNull(any()) }
    }

    @Test
    fun `handleException - Write the failure to the log before failing the session`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()
        val failed = mockk<FailedInteractiveFlowSession>()
        val error = internalBusinessExceptionOf("manager.failed", IllegalStateException("Broken"))
        coEvery { sessionManager.markAsFailedIfNotRecoverable(session, error) } returns failed

        util.handleException(session, error)

        coVerifyOrder {
            exceptionHandler.record(error, error)
            sessionManager.markAsFailedIfNotRecoverable(session, error)
        }
    }

    @Test
    fun `handleException - Write nothing for a recoverable exception`() = runTest {
        val session = mockk<OnGoingInteractiveFlowSession>()

        assertThrows<BusinessException> {
            util.handleException(session, recoverableBusinessExceptionOf("some.detail", "some.description"))
        }

        verify(exactly = 0) { exceptionHandler.record(any(), any()) }
    }

    @Test
    fun `handleException - Write nothing for a failure the session is not failed with`() = runTest {
        val session = mockk<CompletedInteractiveFlowSession>()

        val result = util.handleException(session, internalBusinessExceptionOf("manager.failed"))

        assertSame(session, result)
        verify(exactly = 0) { exceptionHandler.record(any(), any()) }
    }
}
