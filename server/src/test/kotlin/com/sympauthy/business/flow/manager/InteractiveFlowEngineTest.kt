package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.CONCURRENT_MODIFICATION_DETAILS_ID
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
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
        assertEquals(InteractiveFlowStepPage.Error, result.step)
    }

    @Test
    fun `advance - Hands a completed session back again where its initiating step allows it`() = runTest {
        val session = completedSession()
        val handler = mockk<InteractiveFlowStepHandler> { every { handsOffOnce } returns false }
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.step)
    }

    /** A reload, a second tab or the loser of a double submit, once the hand-off went to the completing call. */
    @Test
    fun `advance - Tells a completed session it is over where its initiating step hands off once`() = runTest {
        val session = completedSession()
        val handler = mockk<InteractiveFlowStepHandler> { every { handsOffOnce } returns true }
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.AlreadyCompleted, result.step)
    }

    @Test
    fun `advance - Cancelled session maps to Cancel`() = runTest {
        val session = cancelledSession()

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(InteractiveFlowStepPage.Cancel, result.step)
    }

    @Test
    fun `advance - A step that still needs a step yields it`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

        val result = engine.advance(session)

        assertSame(session, result.session)
        assertEquals(SIGN_IN_ANY_ACCOUNT, result.step)
    }

    @Test
    fun `advance - All steps resolved applies the terminal effect and completes the session`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val completed = completedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { handler.prepareTerminalEffect(marked) } returns effect
        coEvery { sessionManager.markAsCompleted(marked) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.step)
        coVerify(exactly = 1) { effect.apply() }
    }

    @Test
    fun `advance - A failing terminal effect fails the session and maps to Error`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val error = mockk<BusinessException>()
        val failed = failedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.Fail(error)
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failed

        val result = engine.advance(session)

        assertSame(failed, result.session)
        assertEquals(InteractiveFlowStepPage.Error, result.step)
    }

    @Test
    fun `advance - Marks a resolved step complete even when a later step still needs a step`() = runTest {
        // Regression: the CONFIRM gate resolves and must be recorded as completed even though the following
        // MFA step still yields a step (so the whole session is not yet complete and complete() is never
        // reached). `markStepAsCompleted` returning `afterConfirm` is what surfaces as the result session,
        // so reaching the assertion proves CONFIRM was marked complete as the engine handed off.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)
        )
        val afterConfirm = onGoingSession(
            listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT)
        )
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_ENROLLMENT) } returns mfaHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM)
        } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterConfirm) } returns InteractiveFlowStepPage.MfaSelectionForEnrollment

        val result = engine.advance(session)

        assertSame(afterConfirm, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, result.step)
    }

    @Test
    fun `advance - Inserts a follow-up step right after the resolving one then visits it`() = runTest {
        // The first step resolves and declares a follow-up; the engine inserts it right after and the walk
        // visits it.
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val grown = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val oauth2Handler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns oauth2Handler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { oauth2Handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { oauth2Handler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery {
            sessionManager.insertStepAfter(
                marked,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.OAUTH2_AUTHORIZE,
            )
        } returns grown
        coEvery { mfaHandler.nextPageOrNull(grown) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertSame(grown, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.step)
    }

    @Test
    fun `advance - Inserts a follow-up right after a mid-list gate, ahead of the step it guards`() = runTest {
        // REAUTHENTICATION is a *middle* gate: when it resolves and declares an MFA challenge, the engine must
        // insert the challenge right after it (before the trailing sensitive step), not at the list end, so
        // the guarded step (e.g. a provider link) can never run before the second factor. MFA_ENROLLMENT
        // stands in here for the trailing sensitive step.
        val session = onGoingSession(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            initiatingStep = InteractiveFlowStep.MFA_ENROLLMENT,
        )
        val afterConfirm = onGoingSession(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            initiatingStep = InteractiveFlowStep.MFA_ENROLLMENT,
        )
        val afterReauth = onGoingSession(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            initiatingStep = InteractiveFlowStep.MFA_ENROLLMENT,
        )
        val grown = onGoingSession(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            initiatingStep = InteractiveFlowStep.MFA_ENROLLMENT,
        )
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val reauthHandler = mockk<InteractiveFlowStepHandler>()
        val mfaChallengeHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaChallengeHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM)
        } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery { reauthHandler.nextPageOrNull(afterConfirm) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterConfirm, InteractiveFlowStep.REAUTHENTICATION)
        } returns afterReauth
        coEvery {
            reauthHandler.followUpSteps(afterReauth)
        } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery {
            sessionManager.insertStepAfter(
                afterReauth,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.REAUTHENTICATION,
            )
        } returns grown
        coEvery {
            mfaChallengeHandler.nextPageOrNull(grown)
        } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertSame(grown, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.step)
    }

    @Test
    fun `advance - Inserts a new follow-up after an already-present sibling, keeping declared order`() = runTest {
        // A handler declaring several follow-ups [alreadyPresent, new] must keep their declared order: the new
        // one lands right after the already-present sibling, not back at the resolving step. Here
        // OAUTH2_AUTHORIZE resolves and declares [MFA_ENROLLMENT (already present), MFA_CHALLENGE (new)], so
        // MFA_CHALLENGE must be inserted after MFA_ENROLLMENT.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_ENROLLMENT)
        )
        val marked = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_ENROLLMENT)
        )
        val grown = onGoingSession(
            listOf(
                InteractiveFlowStep.OAUTH2_AUTHORIZE,
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.MFA_CHALLENGE,
            )
        )
        val oauth2Handler = mockk<InteractiveFlowStepHandler>()
        val mfaEnrollmentHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns oauth2Handler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_ENROLLMENT) } returns mfaEnrollmentHandler
        coEvery { oauth2Handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { oauth2Handler.followUpSteps(marked) } returns listOf(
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

        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, result.step)
        // The new follow-up is inserted after the already-present sibling, not after the resolving step.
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
        // The follow-up is already on the session, so no insert happens; the walk moves on to it.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val marked = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val oauth2Handler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns oauth2Handler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { oauth2Handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { oauth2Handler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery { mfaHandler.nextPageOrNull(marked) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

        val result = engine.advance(session)

        assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, result.step)
    }

    @Test
    fun `advance - Completes the session once then applies every terminal effect in order`() = runTest {
        // Both steps are resolved: each is marked complete as the engine hands off, then every terminal
        // effect runs in order on the fully-marked session before the single completion transition.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val afterFirst = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val afterSecond = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val completed = completedSession()
        val oauth2Handler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns oauth2Handler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { oauth2Handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns afterFirst
        coEvery { oauth2Handler.followUpSteps(afterFirst) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterFirst) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterFirst, InteractiveFlowStep.MFA_CHALLENGE)
        } returns afterSecond
        coEvery { mfaHandler.followUpSteps(afterSecond) } returns emptyList()
        val oauth2Effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        val mfaEffect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { oauth2Handler.prepareTerminalEffect(afterSecond) } returns oauth2Effect
        coEvery { mfaHandler.prepareTerminalEffect(afterSecond) } returns mfaEffect
        coEvery { sessionManager.markAsCompleted(afterSecond) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.step)
        // Terminal effects are prepared on the fully-marked session and applied after the completion write,
        // both in step order.
        coVerifyOrder {
            oauth2Handler.prepareTerminalEffect(afterSecond)
            mfaHandler.prepareTerminalEffect(afterSecond)
            sessionManager.markAsCompleted(afterSecond)
            oauth2Effect.apply()
            mfaEffect.apply()
        }
    }

    @Test
    fun `currentStepOrNull - Returns the first step that still needs a step`() = runTest {
        // CONFIRM has resolved (null step) but REAUTHENTICATION still needs the sign-in step.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION)
        )
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        val reauthHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns null
        coEvery { reauthHandler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

        assertEquals(InteractiveFlowStep.REAUTHENTICATION, engine.currentStepOrNull(session))
    }

    @Test
    fun `currentStepOrNull - Stops at the earliest unresolved step`() = runTest {
        // The first step already yields a step, so later handlers are never consulted.
        val session = onGoingSession(
            listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION)
        )
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        coEvery { confirmHandler.nextPageOrNull(session) } returns InteractiveFlowStepPage.Confirm

        assertEquals(InteractiveFlowStep.CONFIRM, engine.currentStepOrNull(session))
    }

    @Test
    fun `currentStepOrNull - Returns null when every step has resolved`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null

        assertNull(engine.currentStepOrNull(session))
    }

    @Test
    fun `currentStepOrNull - Returns the first unresolved step and its step, completing and inserting nothing`() =
        runTest {
            val session = onGoingSession(
                listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION)
            )
            val confirmHandler = mockk<InteractiveFlowStepHandler>()
            val reauthHandler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
            every { handlerRegistry.getForStep(InteractiveFlowStep.REAUTHENTICATION) } returns reauthHandler
            coEvery { confirmHandler.nextPageOrNull(session) } returns null
            coEvery { reauthHandler.nextPageOrNull(session) } returns SIGN_IN_ANY_ACCOUNT

            assertEquals(
                InteractiveFlowCurrentStep(
                    InteractiveFlowStep.REAUTHENTICATION, SIGN_IN_ANY_ACCOUNT
                ),
                engine.currentStepOrNull(session)
            )
            coVerify(exactly = 0) { sessionManager.markStepAsCompleted(any(), any()) }
            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `currentStepOrNull - Returns null when every step has resolved`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null

        assertNull(engine.currentStepOrNull(session))
    }

    @Test
    fun `advance - Promotes what the session signed up between preparing the terminal effects and applying them`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), userId = userId)
            val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), userId = userId)
            val completed = completedSession()
            val handler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
            coEvery { handler.nextPageOrNull(session) } returns null
            coEvery {
                sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
            } returns marked
            coEvery { handler.followUpSteps(marked) } returns emptyList()
            val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
            coEvery { handler.prepareTerminalEffect(marked) } returns effect
            coEvery { sessionManager.markAsCompleted(marked) } returns completed
            justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

            assertSame(completed, engine.advance(session).session)

            // The order `docs/design/provisional-user.md` sets for the completion transaction.
            coVerifyOrder {
                handler.prepareTerminalEffect(marked)
                provisionalAccountManager.promote(marked)
                sessionManager.markAsCompleted(marked)
                effect.apply()
            }
        }

    @Test
    fun `advance - A refused terminal effect neither promotes nor completes the session`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), userId = userId)
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE), userId = userId)
        val error = mockk<BusinessException>()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.Fail(error)
        coEvery { sessionManager.markAsFailedIfNotRecoverable(marked, error) } returns failedSession()

        engine.advance(session)

        coVerify(exactly = 0) { provisionalAccountManager.promote(any()) }
        coVerify(exactly = 0) { sessionManager.markAsCompleted(any()) }
    }

    @Test
    fun `advance - Completes a session whose steps have no terminal effect`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val completed = completedSession()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        coEvery { handler.prepareTerminalEffect(marked) } returns PreparedTerminalEffect.None
        coEvery { sessionManager.markAsCompleted(marked) } returns completed
        justRun { sessionManager.recordEnded(completed, any(), COMPLETED, null) }

        val result = engine.advance(session)

        assertSame(completed, result.session)
        assertEquals(InteractiveFlowStepPage.Complete, result.step)
    }

    @Test
    fun `advance - A session that moved while its effects were prepared applies none of them`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val marked = onGoingSession(listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns handler
        coEvery { handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns marked
        coEvery { handler.followUpSteps(marked) } returns emptyList()
        val effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { handler.prepareTerminalEffect(marked) } returns effect
        coEvery { sessionManager.markAsCompleted(marked) } throws
                interactiveFlowSessionConcurrentModificationExceptionOf(marked)

        val refusal = runCatching { engine.advance(session) }.exceptionOrNull()

        val failure = assertInstanceOf(BusinessException::class.java, refusal)
        assertEquals(CONCURRENT_MODIFICATION_DETAILS_ID, failure.detailsId)
        coVerify(exactly = 0) { effect.apply() }
    }

    @Test
    fun `advance - A terminal effect refused by a later step applies none prepared before it`() = runTest {
        val session = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val afterFirst = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val afterSecond = onGoingSession(
            listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE, InteractiveFlowStep.MFA_CHALLENGE)
        )
        val error = mockk<BusinessException>()
        val oauth2Handler = mockk<InteractiveFlowStepHandler>()
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE) } returns oauth2Handler
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { oauth2Handler.nextPageOrNull(session) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(session, InteractiveFlowStep.OAUTH2_AUTHORIZE)
        } returns afterFirst
        coEvery { oauth2Handler.followUpSteps(afterFirst) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterFirst) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterFirst, InteractiveFlowStep.MFA_CHALLENGE)
        } returns afterSecond
        coEvery { mfaHandler.followUpSteps(afterSecond) } returns emptyList()
        val oauth2Effect = mockk<PreparedTerminalEffect.Apply>(relaxed = true)
        coEvery { oauth2Handler.prepareTerminalEffect(afterSecond) } returns oauth2Effect
        coEvery { mfaHandler.prepareTerminalEffect(afterSecond) } returns PreparedTerminalEffect.Fail(error)
        coEvery { sessionManager.markAsFailedIfNotRecoverable(afterSecond, error) } returns failedSession()

        assertEquals(InteractiveFlowStepPage.Error, engine.advance(session).step)

        coVerify(exactly = 0) { oauth2Effect.apply() }
    }

    private fun onGoingSession(
        steps: List<InteractiveFlowStep>,
        initiatingStep: InteractiveFlowStep = steps.first(),
        userId: UUID? = null,
    ) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps,
        initiatingStep = initiatingStep,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        userId = userId,
    )

    private fun completedSession() = CompletedInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE),
        initiatingStep = InteractiveFlowStep.OAUTH2_AUTHORIZE,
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
        steps = listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE),
        initiatingStep = InteractiveFlowStep.OAUTH2_AUTHORIZE,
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
        steps = listOf(InteractiveFlowStep.OAUTH2_AUTHORIZE),
        initiatingStep = InteractiveFlowStep.OAUTH2_AUTHORIZE,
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
