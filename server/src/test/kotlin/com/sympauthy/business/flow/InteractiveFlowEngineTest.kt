package com.sympauthy.business.flow

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.ConsentAwareCollectedClaimManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.securitycontext.UserSecurityContextManager
import com.sympauthy.business.sharedsignals.SecurityEventManager
import com.sympauthy.business.user.ProvisionalAccountManager
import com.sympauthy.business.validationcode.ValidationCodeMedia
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.FlowMetrics.SessionEnding.COMPLETED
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
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowEngineTest {

    private val handlerRegistry = mockk<InteractiveFlowHandlerRegistry>()
    private val sessionManager = mockk<InteractiveFlowSessionManager>()
    private val provisionalAccountManager = mockk<ProvisionalAccountManager>(relaxed = true)
    private val userSecurityContextManager = mockk<UserSecurityContextManager>(relaxed = true)
    private val authorizationManager = mockk<OAuth2AuthorizeInteractiveFlowTypeManager>()
    private val consentAwareCollectedClaimManager = mockk<ConsentAwareCollectedClaimManager>()
    private val engine = InteractiveFlowEngine(
        handlerRegistry,
        sessionManager,
        provisionalAccountManager,
        userSecurityContextManager,
        InteractiveFlowWalkContextOpener(authorizationManager, consentAwareCollectedClaimManager),
        CustomSpanTracer(OpenTelemetry.noop()),
        SecurityEventManager(mockk(), mockk(), mockk(), mockk(), mockk())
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
        coEvery { handler.nextPageOrNull(session, any()) } returns SIGN_IN_ANY_ACCOUNT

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
        coEvery { handler.nextPageOrNull(session, any()) } returns InteractiveFlowStepPage.CollectClaims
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { confirmHandler.nextPageOrNull(session, any()) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM) } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery {
            mfaHandler.nextPageOrNull(afterConfirm, any())
        } returns InteractiveFlowStepPage.MfaSelectionForEnrollment

        val result = engine.advance(session)

        assertSame(afterConfirm, result.session)
        assertEquals(InteractiveFlowStepPage.MfaSelectionForEnrollment, result.page)
    }

    @Test
    fun `advance - Reads the record and the claims once for the claims step and the claim validation step`() =
        runTest {
            val userId = UUID.randomUUID()
            val session = onGoingSession(
                listOf(InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION),
                userId = userId
            )
            val afterClaims = onGoingSession(
                listOf(InteractiveFlowStep.CLAIMS, InteractiveFlowStep.CLAIMS_VALIDATION),
                userId = userId
            )
            val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize> {
                every { consentedScopes } returns listOf("profile")
            }
            val client = mockk<Client>()
            val collectedClaims = listOf(mockk<CollectedClaim>())
            coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
            coEvery { authorizationManager.getClient(oauth2) } returns client
            coEvery {
                consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, listOf("profile"))
            } returns collectedClaims
            val claimsHandler = mockk<InteractiveFlowStepHandler>()
            val validationHandler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.CLAIMS) } returns claimsHandler
            every { handlerRegistry.getForStep(InteractiveFlowStep.CLAIMS_VALIDATION) } returns validationHandler
            coEvery { claimsHandler.nextPageOrNull(session, any()) } coAnswers {
                secondArg<InteractiveFlowWalkContext>().findClaimsCollectedInFlow()
                null
            }
            coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CLAIMS) } returns afterClaims
            coEvery { claimsHandler.followUpSteps(afterClaims) } returns emptyList()
            coEvery { validationHandler.nextPageOrNull(afterClaims, any()) } coAnswers {
                val walkContext = secondArg<InteractiveFlowWalkContext>()
                assertSame(collectedClaims, walkContext.findClaimsCollectedInFlow())
                assertSame(oauth2, walkContext.fetchOAuth2())
                assertSame(client, walkContext.getClient())
                InteractiveFlowStepPage.ValidateClaims(ValidationCodeMedia.EMAIL)
            }

            engine.advance(session)

            coVerify(exactly = 1) { authorizationManager.fetchOAuth2(any()) }
            coVerify(exactly = 1) { authorizationManager.getClient(any()) }
            coVerify(exactly = 1) {
                consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(any(), any(), any())
            }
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
        coEvery { signInHandler.nextPageOrNull(session, any()) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { signInHandler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery {
            sessionManager.insertStepAfter(marked, InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.SIGN_IN)
        } returns grown
        coEvery { mfaHandler.nextPageOrNull(grown, any()) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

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
        coEvery { confirmHandler.nextPageOrNull(session, any()) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM) } returns afterConfirm
        coEvery { confirmHandler.followUpSteps(afterConfirm) } returns emptyList()
        coEvery { reauthHandler.nextPageOrNull(afterConfirm, any()) } returns null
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
        coEvery {
            mfaChallengeHandler.nextPageOrNull(grown, any())
        } returns InteractiveFlowStepPage.MfaSelectionForChallenge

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
        coEvery { signInHandler.nextPageOrNull(session, any()) } returns null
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
            mfaEnrollmentHandler.nextPageOrNull(grown, any())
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
        coEvery { signInHandler.nextPageOrNull(session, any()) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns marked
        coEvery { signInHandler.followUpSteps(marked) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
        coEvery { mfaHandler.nextPageOrNull(marked, any()) } returns InteractiveFlowStepPage.MfaSelectionForChallenge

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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { confirmHandler.nextPageOrNull(session, any()) } returns null
        coEvery { confirmHandler.followUpSteps(any()) } returns emptyList()
        coEvery { reauthHandler.nextPageOrNull(any(), any()) } returns SIGN_IN_ANY_ACCOUNT

        assertEquals(InteractiveFlowStep.REAUTHENTICATION, engine.currentStepOrNull(session)?.step)
    }

    @Test
    fun `currentStepOrNull - Stops at the earliest unresolved step`() = runTest {
        // The first step already yields a page, so later handlers are never consulted.
        val session = onGoingSession(listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.REAUTHENTICATION))
        val confirmHandler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CONFIRM) } returns confirmHandler
        coEvery { confirmHandler.nextPageOrNull(session, any()) } returns InteractiveFlowStepPage.Confirm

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
            coEvery { confirmHandler.nextPageOrNull(session, any()) } returns null
            coEvery { confirmHandler.followUpSteps(any()) } returns emptyList()
            coEvery { reauthHandler.nextPageOrNull(any(), any()) } returns SIGN_IN_ANY_ACCOUNT

            val current = engine.currentStepOrNull(session)

            assertEquals(InteractiveFlowStep.REAUTHENTICATION, current?.step)
            assertEquals(SIGN_IN_ANY_ACCOUNT, current?.page)
            assertEquals(listOf(InteractiveFlowStep.CONFIRM), current?.session?.completedSteps)
            coVerify(exactly = 0) { sessionManager.markStepAsCompleted(any(), any()) }
            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @Test
    fun `currentStepOrNull - Walks the follow-up a settled step declares before any request inserted it`() =
        runTest {
            // The sign-in is settled, its account written, but the advance inserting the second factor after it
            // has not run: the claims after it are still not where the session stands.
            val session = onGoingSession(
                listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
                userId = UUID.randomUUID()
            )
            val signInHandler = mockk<InteractiveFlowStepHandler>()
            val mfaHandler = mockk<InteractiveFlowStepHandler>()
            every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns signInHandler
            every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
            coEvery { signInHandler.nextPageOrNull(session, any()) } returns null
            coEvery { signInHandler.followUpSteps(any()) } returns listOf(InteractiveFlowStep.MFA_CHALLENGE)
            coEvery {
                mfaHandler.nextPageOrNull(match { InteractiveFlowStep.MFA_CHALLENGE in it.steps }, any())
            } returns InteractiveFlowStepPage.MfaSelectionForChallenge

            val current = engine.currentStepOrNull(session)

            assertEquals(InteractiveFlowStep.MFA_CHALLENGE, current?.step)
            assertEquals(InteractiveFlowStepPage.MfaSelectionForChallenge, current?.page)
            assertEquals(
                listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.CLAIMS),
                current?.session?.steps
            )
            assertEquals(setOf(InteractiveFlowStep.SIGN_IN), current?.session?.completedSteps?.toSet())
            coVerify(exactly = 0) { handlerRegistry.getForStep(InteractiveFlowStep.CLAIMS) }
            coVerify(exactly = 0) { sessionManager.markStepAsCompleted(any(), any()) }
            coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        }

    @ParameterizedTest
    @EnumSource(Standing::class)
    fun `currentStepOrNull - Answers the step advance stops on`(standing: Standing) = runTest {
        val session = standing.session()
        givenStepHandlersReadingFacts()
        givenStepWritesRecordedOnTheSession(standing.advanceWrites)

        val current = engine.currentStepOrNull(session)
        coVerify(exactly = 0) { sessionManager.markStepAsCompleted(any(), any()) }
        coVerify(exactly = 0) { sessionManager.markStepAsIncomplete(any(), any()) }
        coVerify(exactly = 0) { sessionManager.insertStepAfter(any(), any(), any()) }
        val advanced = engine.advance(session)
        val advancedSession = advanced.session as OnGoingInteractiveFlowSession

        assertEquals(standing.expectedStep, current?.step)
        assertEquals(advancedSession.steps.first { it !in advancedSession.completedSteps }, current?.step)
        assertEquals(advanced.page, current?.page)
        assertEquals(advancedSession.steps, current?.session?.steps)
        assertEquals(advancedSession.completedSteps, current?.session?.completedSteps)
    }

    /**
     * Where a session stands on facts alone — an account set, a second factor passed — whatever its step list holds
     * of the follow-ups those facts call for.
     */
    enum class Standing(
        val steps: List<InteractiveFlowStep>,
        val signedIn: Boolean,
        val mfaPassed: Boolean,
        val expectedStep: InteractiveFlowStep,
        val advanceWrites: Set<StepWrite>,
        val completedSteps: List<InteractiveFlowStep> = emptyList(),
    ) {
        NOBODY_SIGNED_IN(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
            signedIn = false,
            mfaPassed = false,
            expectedStep = InteractiveFlowStep.SIGN_IN,
            advanceWrites = emptySet(),
        ),
        SIGNED_IN_BEFORE_THE_SECOND_FACTOR_IS_INSERTED(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CLAIMS,
                InteractiveFlowStep.CLAIMS_VALIDATION
            ),
            signedIn = true,
            mfaPassed = false,
            expectedStep = InteractiveFlowStep.MFA_CHALLENGE,
            advanceWrites = setOf(StepWrite.COMPLETE, StepWrite.INSERT),
        ),
        PROVEN_BEFORE_THE_SECOND_FACTOR_IS_INSERTED(
            steps = listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER),
            signedIn = true,
            mfaPassed = false,
            expectedStep = InteractiveFlowStep.MFA_CHALLENGE,
            advanceWrites = setOf(StepWrite.COMPLETE, StepWrite.INSERT),
        ),
        SECOND_FACTOR_INSERTED(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.CLAIMS
            ),
            signedIn = true,
            mfaPassed = false,
            expectedStep = InteractiveFlowStep.MFA_CHALLENGE,
            advanceWrites = setOf(StepWrite.COMPLETE),
        ),
        SECOND_FACTOR_PASSED(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.CLAIMS
            ),
            signedIn = true,
            mfaPassed = true,
            expectedStep = InteractiveFlowStep.CLAIMS,
            advanceWrites = setOf(StepWrite.COMPLETE),
        ),
        RECORDED_COMPLETE_BUT_NEEDING_ITS_PAGE_AGAIN(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
            signedIn = true,
            mfaPassed = true,
            expectedStep = InteractiveFlowStep.CLAIMS,
            advanceWrites = setOf(StepWrite.COMPLETE, StepWrite.REOPEN),
            completedSteps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
        );

        fun session() = OnGoingInteractiveFlowSession(
            id = UUID.randomUUID(),
            steps = steps,
            completedSteps = completedSteps,
            flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
            initiatingClientId = null,
            uiLocales = emptyList(),
            flowId = "flow-id",
            expirationDate = LocalDateTime.now().plusHours(1),
            startedBy = null,
            passkeyUsable = null,
            handBack = null,
            sessionDate = LocalDateTime.now(),
            userId = if (signedIn) UUID.randomUUID() else null,
            mfaPassedDate = if (mfaPassed) LocalDateTime.now() else null,
        )
    }

    @Test
    fun `currentStepOrNull - Returns null when every step has resolved`() = runTest {
        val session = onGoingSession(listOf(InteractiveFlowStep.SIGN_IN))
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.SIGN_IN) } returns handler
        coEvery { handler.nextPageOrNull(session, any()) } returns null
        coEvery { handler.followUpSteps(any()) } returns emptyList()

        assertNull(engine.currentStepOrNull(session))
    }

    @Test
    fun `currentStepOrNull - Reads the claims again on the next walk`() = runTest {
        val userId = UUID.randomUUID()
        val session = onGoingSession(listOf(InteractiveFlowStep.CLAIMS), userId = userId)
        val oauth2 = mockk<InteractiveFlowSessionTypeOAuth2Authorize> {
            every { consentedScopes } returns null
        }
        val client = mockk<Client>()
        coEvery { authorizationManager.fetchOAuth2(session) } returns oauth2
        coEvery { authorizationManager.getClient(oauth2) } returns client
        coEvery {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(userId, client, emptyList())
        } returns emptyList()
        val handler = mockk<InteractiveFlowStepHandler>()
        every { handlerRegistry.getForStep(InteractiveFlowStep.CLAIMS) } returns handler
        coEvery { handler.nextPageOrNull(session, any()) } coAnswers {
            secondArg<InteractiveFlowWalkContext>().findClaimsCollectedInFlow()
            InteractiveFlowStepPage.CollectClaims
        }

        engine.currentStepOrNull(session)
        engine.currentStepOrNull(session)

        coVerify(exactly = 2) {
            consentAwareCollectedClaimManager.findByUserIdAndCollectedInFlow(any(), any(), any())
        }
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
            coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { handler.nextPageOrNull(session, any()) } returns null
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
        coEvery { signInHandler.nextPageOrNull(session, any()) } returns null
        coEvery { sessionManager.markStepAsCompleted(session, InteractiveFlowStep.SIGN_IN) } returns afterFirst
        coEvery { signInHandler.followUpSteps(afterFirst) } returns emptyList()
        coEvery { mfaHandler.nextPageOrNull(afterFirst, any()) } returns null
        coEvery {
            sessionManager.markStepAsCompleted(afterFirst, InteractiveFlowStep.MFA_CHALLENGE)
        } returns afterSecond
        coEvery { mfaHandler.followUpSteps(afterSecond) } returns emptyList()
    }

    /**
     * A write the walk of [InteractiveFlowEngine.advance] makes on the session.
     */
    enum class StepWrite { COMPLETE, REOPEN, INSERT }

    /**
     * Register a handler for every step a [Standing] reaches, each settled or not by the session's facts alone: the
     * sign-in and the re-authentication by its account, which then calls for a challenge until a second factor is
     * passed, and that challenge by the second factor. The claims and what follows always need their page.
     */
    private fun givenStepHandlersReadingFacts() {
        val untilSignedIn = { session: OnGoingInteractiveFlowSession ->
            if (session.userId == null) SIGN_IN_ANY_ACCOUNT else null
        }
        val secondFactor = { session: OnGoingInteractiveFlowSession ->
            if (session.mfaPassed) emptyList() else listOf(InteractiveFlowStep.MFA_CHALLENGE)
        }
        val handlers = listOf(
            FactStepHandler(InteractiveFlowStep.SIGN_IN, secondFactor, untilSignedIn),
            FactStepHandler(InteractiveFlowStep.REAUTHENTICATION, secondFactor, untilSignedIn),
            FactStepHandler(InteractiveFlowStep.MFA_CHALLENGE) { session ->
                if (session.mfaPassed) null else InteractiveFlowStepPage.MfaSelectionForChallenge
            },
            FactStepHandler(InteractiveFlowStep.CLAIMS) { InteractiveFlowStepPage.CollectClaims },
            FactStepHandler(InteractiveFlowStep.CLAIMS_VALIDATION) { InteractiveFlowStepPage.ValidateClaims(null) },
            FactStepHandler(InteractiveFlowStep.LINK_PROVIDER) {
                InteractiveFlowStepPage.AuthorizeProvider("provider")
            },
        ).associateBy { it.step }
        every { handlerRegistry.getForStep(any()) } answers { handlers.getValue(firstArg()) }
    }

    /**
     * Answer each of the [writes] the walk makes on the session with the session it would read back, as the database
     * would. Only those the walk makes are stubbed, since a stub it never reaches fails the test.
     */
    private fun givenStepWritesRecordedOnTheSession(writes: Set<StepWrite>) {
        if (StepWrite.COMPLETE in writes) {
            coEvery { sessionManager.markStepAsCompleted(any(), any()) } answers {
                firstArg<OnGoingInteractiveFlowSession>().withStepCompleted(secondArg())
            }
        }
        if (StepWrite.REOPEN in writes) {
            coEvery { sessionManager.markStepAsIncomplete(any(), any()) } answers {
                firstArg<OnGoingInteractiveFlowSession>().withStepIncomplete(secondArg())
            }
        }
        if (StepWrite.INSERT in writes) {
            coEvery { sessionManager.insertStepAfter(any(), any(), any()) } answers {
                firstArg<OnGoingInteractiveFlowSession>().withStepInsertedAfter(secondArg(), thirdArg())
            }
        }
    }

    /**
     * A step settled by [page] answering null on the session, adding [followUps] once it is.
     */
    private class FactStepHandler(
        override val step: InteractiveFlowStep,
        private val followUps: (OnGoingInteractiveFlowSession) -> List<InteractiveFlowStep> = { emptyList() },
        private val page: (OnGoingInteractiveFlowSession) -> InteractiveFlowStepPage?
    ) : InteractiveFlowStepHandler {
        override suspend fun nextPageOrNull(
            session: OnGoingInteractiveFlowSession,
            walkContext: InteractiveFlowWalkContext
        ) = page(session)
        override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession) = followUps(session)
        override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession) = PreparedUndo.Pass
        override suspend fun debugInformation(session: InteractiveFlowSession) = emptyList<DebugInformation>()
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
        passkeyUsable = null,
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
        passkeyUsable = null,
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
        passkeyUsable = null,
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
        passkeyUsable = null,
        handBack = null,
        errorDetailsId = "error",
        errorDate = LocalDateTime.now(),
    )
}
