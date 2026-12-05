package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import com.sympauthy.business.flow.model.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.flow.model.interactiveFlowSessionConcurrentModificationExceptionOf
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.manager.ProvisionalAccountManager
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import com.sympauthy.platform.monitoring.telemetry.manager.FlowMetrics.SessionEnding.COMPLETED
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.justRun
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowEngineTest {

    private val handlerRegistry = mockk<InteractiveFlowHandlerRegistry>()
    private val sessionManager = mockk<InteractiveFlowSessionManager>()
    private val provisionalAccountManager = mockk<ProvisionalAccountManager>(relaxed = true)
    private val userSecurityContextManager = mockk<UserSecurityContextManager>(relaxed = true)
    private val engine = InteractiveFlowEngine(
        handlerRegistry,
        sessionManager,
        provisionalAccountManager,
        userSecurityContextManager,
        CustomSpanTracer(OpenTelemetry.noop())
    )

    @Test
    fun `advance - Failed session maps to Error`() = runTest {
        val session = failedSession()

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.Error, result.page)
    }

    /** No step handler is stubbed: reaching the assertion is proof only the type was asked. */
    @Test
    fun `advance - Hands a completed session back again where its type allows it`() = runTest {
        val session = completedSession(InteractiveFlowType.MFA_ENROLLMENT)
        val typeHandler = mockk<InteractiveFlowTypeHandler> { every { handsOffOnce } returns false }
        every { handlerRegistry.getForFlowType(InteractiveFlowType.MFA_ENROLLMENT) } returns typeHandler

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.page)
    }

    /** A reload, a second tab or the loser of a double submit, once the hand-off went to the completing call. */
    @Test
    fun `advance - Tells a completed session it is over where its type hands off once`() = runTest {
        val session = completedSession(InteractiveFlowType.OAUTH2_AUTHORIZE)
        val typeHandler = mockk<InteractiveFlowTypeHandler> { every { handsOffOnce } returns true }
        every { handlerRegistry.getForFlowType(InteractiveFlowType.OAUTH2_AUTHORIZE) } returns typeHandler

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.AlreadyCompleted, result.page)
    }

    @Test
    fun `advance - Cancelled session maps to Cancel`() = runTest {
        val session = cancelledSession()

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.Cancel, result.page)
    }

    @Test
    fun `advance - A step that still needs its page yields it`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(SIGN_IN_ANY_ACCOUNT, result.page)
    }

    @Test
    fun `advance - Takes a step recorded completed that needs its page again out of the record`() = runTest {
        val session = onGoingSession(
            listOf(InteractiveFlowStep.CLAIMS),
            completedSteps = listOf(InteractiveFlowStep.CLAIMS)
        )
        val reopened = onGoingSession(listOf(InteractiveFlowStep.CLAIMS))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CLAIMS) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns InteractiveFlowStepPage.CollectClaims
        coEvery { sessionManager.markStepAsIncomplete(session, InteractiveFlowStep.CLAIMS) } returns reopened

        val result = engine.advance(session)

        assertSame(reopened, result.session)
        assertEquals(InteractiveFlowStepPage.CollectClaims, result.page)
    }

    @Test
    fun `advance - All steps resolved applies the terminal effect and completes the session`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val completed = completedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { handler.prepareTerminalEffect(marked) } returns effect
        givenTypeEffect(marked, PreparedTerminalEffect.None)
        coEvery { sessionManager.markAsCompleted(marked) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.page)
        coVerify(exactly = 1) { effect.apply() }
    }

    @Test
    fun `advance - A failing terminal effect fails the session and maps to Error`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val error = mockk<BusinessException>()
        val failed = failedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.Fail(error)
        givenTypeHandler()
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failed

        val result = engine.advance(session)

        assertSame(failed, result.session)
        assertEquals(InteractiveFlowStepPage.Error, result.page)
    }

    @Test
    fun `advance - Marks a resolved step complete even when a later step still needs its page`() = runTest {
        // Regression: the CONFIRM gate resolves and must be recorded as completed even though the following
        // MFA step still yields a page (so the whole session is not yet complete and complete() is never
        // reached). `markStepAsCompleted` returning `afterConfirm` is what surfaces as the result session,
        // so reaching the assertion proves CONFIRM was marked complete as the engine handed off.
        val session = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT))
        val afterConfirm = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT))
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_ENROLLMENT) } returns mfaHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM) } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterConfirm) } returns InteractiveFlowStepPage.MfaSelectionForEnrollment

        val result = engine.advance(session)

        assertSame(afterConfirm, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, result.page)
    }

    @Test
    fun `advance - Inserts a follow-up step right after the resolving one then visits it`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val grown = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE))
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns signInHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { signInHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { signInHandler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery {
            sessionManager.insertStepAfter(marked, InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.SIGN_IN)
        } returns grown
        coEvery { mfaHandler.nextPageOrNull(grown) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertSame(grown, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.page)
    }

    @Test
    fun `advance - Inserts a follow-up right after a mid-list gate, ahead of the step it guards`() = runTest {
        // REAUTHENTICATION is a *middle* gate: when it resolves and declares an MFA challenge, the engine must
        // insert the challenge right after it (before the trailing sensitive step), not at the list end, so
        // the guarded step (e.g. a provider link) can never run before the second factor. MFA_ENROLLMENT
        // stands in here for the trailing sensitive step.
        val steps = listOf(
            InteractiveFlowStep.CONFIRM,
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.MFA_ENROLLMENT,
        )
        val session = onGoingSession(steps, InteractiveFlowType.MFA_ENROLLMENT)
        val afterConfirm = onGoingSession(steps, InteractiveFlowType.MFA_ENROLLMENT)
        val afterReauth = onGoingSession(steps, InteractiveFlowType.MFA_ENROLLMENT)
        val grown = onGoingSession(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            InteractiveFlowType.MFA_ENROLLMENT,
        )
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val reauthHandler = mockk<InteractiveFlowStepHandler>()
        val mfaChallengeHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaChallengeHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM) } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery { reauthHandler.nextPageOrNull(afterConfirm) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterConfirm, InteractiveFlowStep.REAUTHENTICATION)
        } returns afterReauth
        coEvery { reauthHandler.followUpSteps(afterReauth) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery {
            sessionManager.insertStepAfter(
                afterReauth,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.REAUTHENTICATION,
            )
        } returns grown
        coEvery { mfaChallengeHandler.nextPageOrNull(grown) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertSame(grown, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.page)
    }

    @Test
    fun `advance - Inserts a new follow-up after an already-present sibling, keeping declared order`() = runTest {
        // A handler declaring several follow-ups [alreadyPresent, new] must keep their declared order: the new
        // one lands right after the already-present sibling, not back at the resolving step. Here SIGN_IN
        // resolves and declares [MFA_ENROLLMENT (already present), MFA_CHALLENGE (new)], so MFA_CHALLENGE must
        // be inserted after MFA_ENROLLMENT.
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_ENROLLMENT))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_ENROLLMENT))
        val grown = onGoingSession(
            listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.MFA_CHALLENGE,
            )
        )
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaEnrollmentHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns signInHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_ENROLLMENT) } returns mfaEnrollmentHandler
        coEvery { signInHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { signInHandler.followUpSteps(marked) } returns listOf(
            InteractiveFlowStep.MFA_ENROLLMENT,
            InteractiveFlowStep.MFA_CHALLENGE,
        )
        coEvery {
            sessionManager.insertStepAfter(
                marked,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.MFA_ENROLLMENT,
            )
        } returns grown
        coEvery {
            mfaEnrollmentHandler.nextPageOrNull(grown)
        } returns InteractiveFlowStepPage.MfaSelectionForEnrollment

        val result = engine.advance(session)

        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, result.page)
        coVerify {
            sessionManager.insertStepAfter(
                marked,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.MFA_ENROLLMENT,
            )
        }
    }

    @Test
    fun `advance - Does not re-insert a follow-up step already present`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE))
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns signInHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { signInHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { signInHandler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery { mfaHandler.nextPageOrNull(marked) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.page)
        coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
    }

    @Test
    fun `advance - Completes the session once then applies every terminal effect in order`() = runTest {
        // Both steps are resolved: each is marked complete as the engine hands off, then every terminal
        // effect runs in order on the fully-marked session before the single completion transition.
        val steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
        val session = onGoingSession(steps)
        val afterFirst = onGoingSession(steps)
        val afterSecond = onGoingSession(steps)
        val completed = completedSession()
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        givenBothStepsResolve(session, afterFirst, afterSecond, signInHandler, mfaHandler)
        val signInEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        val mfaEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { signInHandler.prepareTerminalEffect(afterSecond) } returns signInEffect
        coEvery { mfaHandler.prepareTerminalEffect(afterSecond) } returns mfaEffect
        givenTypeEffect(afterSecond, PreparedTerminalEffect.None)
        coEvery { sessionManager.markAsCompleted(afterSecond) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.page)
        coVerifyOrder {
            signInHandler.prepareTerminalEffect(afterSecond)
            mfaHandler.prepareTerminalEffect(afterSecond)
            sessionManager.markAsCompleted(afterSecond)
            signInEffect.apply()
            mfaEffect.apply()
        }
    }

    @Test
    fun `advance - Prepares the terminal effect of the type after every step's and applies it last`() = runTest {
        val steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
        val session = onGoingSession(steps)
        val afterFirst = onGoingSession(steps)
        val afterSecond = onGoingSession(steps)
        val completed = completedSession()
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        givenBothStepsResolve(session, afterFirst, afterSecond, signInHandler, mfaHandler)
        val signInEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        val mfaEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        val typeEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { signInHandler.prepareTerminalEffect(afterSecond) } returns signInEffect
        coEvery { mfaHandler.prepareTerminalEffect(afterSecond) } returns mfaEffect
        val typeHandler = givenTypeEffect(afterSecond, typeEffect)
        coEvery { sessionManager.markAsCompleted(afterSecond) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        assertSame(completed, engine.advance(session).session)

        coVerifyOrder {
            signInHandler.prepareTerminalEffect(afterSecond)
            mfaHandler.prepareTerminalEffect(afterSecond)
            typeHandler.prepareTerminalEffect(afterSecond)
            sessionManager.markAsCompleted(afterSecond)
            signInEffect.apply()
            mfaEffect.apply()
            typeEffect.apply()
        }
    }

    @Test
    fun `advance - A terminal effect the type refuses fails the session and applies no step's`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
        val error = mockk<BusinessException>()
        val failed = failedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        val stepEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { handler.prepareTerminalEffect(marked) } returns stepEffect
        givenTypeEffect(marked, PreparedTerminalEffect.Fail(error))
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failed

        val result = engine.advance(session)

        assertSame(failed, result.session)
        assertEquals(InteractiveFlowStepPage.Error, result.page)
        coVerify(exactly = 0) { stepEffect.apply() }
        coVerify(exactly = 0) { provisionalAccountManager.promote(any()) }
        coVerify(exactly = 0) { sessionManager.markAsCompleted(any()) }
    }

    @Test
    fun `advance - A terminal effect a step refuses fails the session before the type's is prepared`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val error = mockk<BusinessException>()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.Fail(error)
        val typeHandler = givenTypeHandler()
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failedSession()

        assertEquals(InteractiveFlowStepPage.Error, engine.advance(session).page)

        coVerify(exactly = 0) { typeHandler.prepareTerminalEffect(any()) }
    }

    @Test
    fun `currentStepOrNull - Returns the first step that still needs its page`() = runTest {
        // CONFIRM has resolved (no page) but REAUTHENTICATION still needs the sign-in page.
        val session = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION))
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val reauthHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery { reauthHandler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

        assertEquals(InteractiveFlowStep.REAUTHENTICATION, engine.currentStepOrNull(session)?.step)
    }

    @Test
    fun `currentStepOrNull - Stops at the earliest unresolved step`() = runTest {
        // The first step already yields a page, so later handlers are never consulted.
        val session = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION))
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns InteractiveFlowStepPage.Confirm

        assertEquals(InteractiveFlowStep.CONFIRM, engine.currentStepOrNull(session)?.step)
    }

    @Test
    fun `currentStepOrNull - Returns the first unresolved step and its page, completing and inserting nothing`() =
        runTest {
            val session = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION))
            val confirmHandler = mockk<InteractiveFlowStepHandler>()
            val reauthHandler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
            every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
            coEvery { confirmHandler.nextPageOrNull(session) } returns null
            coEvery { reauthHandler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

            assertEquals(
                InteractiveFlowCurrentStep(InteractiveFlowStep.REAUTHENTICATION, SIGN_IN_ANY_ACCOUNT),
                engine.currentStepOrNull(session)
            )
            coVerify(exactly = 0) { sessionManager.markStepAsCompleted(any(), any()) }
            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `currentStepOrNull - Returns null when every step has resolved`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null

        assertNull(engine.currentStepOrNull(session))
    }

    @Test
    fun `advance - Promotes what the session signed up between preparing the terminal effects and applying them`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
            val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
            val completed = completedSession()
            val handler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
            coEvery { handler.nextPageOrNull(session) } returns null
            coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
            coEvery { handler.followUpSteps(marked) } returns emptyList()
            val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
            coEvery { handler.prepareTerminalEffect(marked) } returns effect
            val typeHandler = givenTypeEffect(marked, PreparedTerminalEffect.None)
            coEvery { sessionManager.markAsCompleted(marked) } returns completed
            justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

            assertSame(completed, engine.advance(session).session)

            // The order `docs/design/provisional-user.md` sets for the completion transaction.
            coVerifyOrder {
                handler.prepareTerminalEffect(marked)
                typeHandler.prepareTerminalEffect(marked)
                provisionalAccountManager.promote(marked)
                sessionManager.markAsCompleted(marked)
                effect.apply()
            }
        }

    @Test
    fun `advance - A refused terminal effect neither promotes nor completes the session`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN), userId = userId)
        val error = mockk<BusinessException>()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.Fail(error)
        givenTypeHandler()
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failedSession()

        engine.advance(session)

        coVerify(exactly = 0) { provisionalAccountManager.promote(any()) }
        coVerify(exactly = 0) { sessionManager.markAsCompleted(any()) }
    }

    @Test
    fun `advance - Completes a session whose steps and type have no terminal effect`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val completed = completedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.None
        givenTypeEffect(marked, PreparedTerminalEffect.None)
        coEvery { sessionManager.markAsCompleted(marked) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.page)
    }

    @Test
    fun `advance - A session that moved while its effects were prepared applies none of them`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val marked = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        val typeEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { handler.prepareTerminalEffect(marked) } returns effect
        givenTypeEffect(marked, typeEffect)
        coEvery { sessionManager.markAsCompleted(marked) } throws
            interactiveFlowSessionConcurrentModificationExceptionOf(marked)

        val refusal = runCatching { engine.advance(session) }.exceptionOrNull()

        val failure = assertInstanceOf(BusinessException::class.java, refusal)
        assertEquals(CONCURRENT_MODIFICATION_DETAILS_ID, failure.detailsId)
        coVerify(exactly = 0) { effect.apply() }
        coVerify(exactly = 0) { typeEffect.apply() }
    }

    @Test
    fun `advance - A terminal effect refused by a later step applies none prepared before it`() = runTest {
        val steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE)
        val session = onGoingSession(steps)
        val afterFirst = onGoingSession(steps)
        val afterSecond = onGoingSession(steps)
        val error = mockk<BusinessException>()
        val signInHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        givenBothStepsResolve(session, afterFirst, afterSecond, signInHandler, mfaHandler)
        val signInEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { signInHandler.prepareTerminalEffect(afterSecond) } returns signInEffect
        coEvery { mfaHandler.prepareTerminalEffect(afterSecond) } returns PreparedTerminalEffect.Fail(error)
        givenTypeHandler()
        coEvery { sessionManager.markAsFailedIfNotRecoverable(afterSecond, error) } returns failedSession()

        assertEquals(InteractiveFlowStepPage.Error, engine.advance(session).page)

        coVerify(exactly = 0) { signInEffect.apply() }
    }

    /**
     * Resolve [InteractiveFlowStep.SIGN_IN] then [InteractiveFlowStep.MFA_CHALLENGE] on [session], neither declaring
     * a follow-up, leaving [afterSecond] for the completion to prepare its effects on.
     */
    private fun givenBothStepsResolve(
        session: OnGoingInteractiveFlowSession,
        afterFirst: OnGoingInteractiveFlowSession,
        afterSecond: OnGoingInteractiveFlowSession,
        signInHandler: InteractiveFlowStepHandler,
        mfaHandler: InteractiveFlowStepHandler
    ) {
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns signInHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { signInHandler.nextPageOrNull(session) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns afterFirst
        coEvery { signInHandler.followUpSteps(afterFirst) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterFirst) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterFirst, InteractiveFlowStep.MFA_CHALLENGE)
        } returns afterSecond
        coEvery { mfaHandler.followUpSteps(afterSecond) } returns emptyList()
    }

    /**
     * Register the handler of the type every [onGoingSession] runs, asked for nothing: the completion looks it up
     * before it prepares any step's effect.
     */
    private fun givenTypeHandler(): InteractiveFlowTypeHandler {
        val typeHandler = mockk<InteractiveFlowTypeHandler>()
        every { handlerRegistry.getForFlowType(InteractiveFlowType.OAUTH2_AUTHORIZE) } returns typeHandler
        return typeHandler
    }

    private fun givenTypeEffect(
        session: OnGoingInteractiveFlowSession,
        effect: PreparedTerminalEffect
    ): InteractiveFlowTypeHandler = givenTypeHandler().also { typeHandler ->
        coEvery { typeHandler.prepareTerminalEffect(session) } returns effect
    }

    private fun onGoingSession(
        steps: List<InteractiveFlowStep>,
        flowType: InteractiveFlowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        userId: UUID? = null,
        completedSteps: List<InteractiveFlowStep> = emptyList(),
    ) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps,
        completedSteps = completedSteps,
        flowType = flowType,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        userId = userId,
    )

    private fun completedSession(
        flowType: InteractiveFlowType = InteractiveFlowType.OAUTH2_AUTHORIZE
    ) = CompletedInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.SIGN_IN),
        flowType = flowType,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = InteractiveFlowHandBack(
            uri = URI.create("https://client.example.com/callback"),
            type = InteractiveFlowRedirectType.AUTHORIZATION_CODE
        ),
        sessionDate = LocalDateTime.now(),
        userId = UUID.randomUUID(),
        completeDate = LocalDateTime.now(),
    )

    private fun cancelledSession() = CancelledInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.SIGN_IN),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = InteractiveFlowHandBack(
            uri = URI.create("https://client.example.com/callback"),
            type = InteractiveFlowRedirectType.AUTHORIZATION_CODE
        ),
        userId = UUID.randomUUID(),
        cancelDate = LocalDateTime.now(),
    )

    private fun failedSession() = FailedInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.SIGN_IN),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = null,
        errorDetailsId = "error",
        errorDate = LocalDateTime.now(),
    )
}
