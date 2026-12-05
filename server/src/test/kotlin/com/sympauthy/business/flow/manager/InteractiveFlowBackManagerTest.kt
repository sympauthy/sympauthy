package com.sympauthy.business.flow.manager

import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStep.CLAIMS
import com.sympauthy.business.flow.model.InteractiveFlowStep.CLAIMS_VALIDATION
import com.sympauthy.business.flow.model.InteractiveFlowStep.MFA_CHALLENGE
import com.sympauthy.business.flow.model.InteractiveFlowStep.PASSWORD_RESET
import com.sympauthy.business.flow.model.InteractiveFlowStep.PASSWORD_RESET_VALIDATION
import com.sympauthy.business.flow.model.InteractiveFlowStep.SIGN_IN
import com.sympauthy.business.flow.model.InteractiveFlowStep.TOTP_CHALLENGE
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedBack
import com.sympauthy.business.flow.model.PreparedUndo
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
import java.time.LocalDateTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class InteractiveFlowBackManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    private val handlers = mutableMapOf<InteractiveFlowStep, InteractiveFlowStepHandler>()

    private val manager by lazy {
        InteractiveFlowBackManager(
            handlerRegistry = InteractiveFlowHandlerRegistry(
                handlers = handlers.values.toList(),
                credentialAppliers = emptyList(),
                flowTypeHandlers = emptyList()
            ),
            sessionManager = sessionManager
        )
    }

    private fun handlerOf(
        step: InteractiveFlowStep,
        undo: PreparedUndo = PreparedUndo.Pass,
        withdrawal: PreparedUndo.Apply? = null,
        servedBeside: Set<InteractiveFlowStep> = emptySet()
    ) {
        handlers[step] = FakeHandler(step, undo, withdrawal, servedBeside)
    }

    /**
     * A handler answering only what going back asks of it: the walk asks some handlers and not others, and that is
     * what these tests observe, so a mock stubbing every handler alike would leave stubs unused.
     */
    private class FakeHandler(
        override val step: InteractiveFlowStep,
        private val undo: PreparedUndo,
        private val withdrawal: PreparedUndo.Apply?,
        override val pageServedBeside: Set<InteractiveFlowStep>
    ) : InteractiveFlowStepHandler {
        override suspend fun nextPageOrNull(session: OnGoingInteractiveFlowSession) = error("Not asked.")
        override suspend fun debugInformation(session: InteractiveFlowSession) = error("Not asked.")
        override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession) = undo
        override suspend fun prepareWithdrawal(session: OnGoingInteractiveFlowSession) = withdrawal
    }

    private fun session(vararg steps: InteractiveFlowStep) = OnGoingInteractiveFlowSession(
        id = UUID.randomUUID(),
        steps = steps.toList(),
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        handBack = null,
        sessionDate = LocalDateTime.now(),
        userId = null,
    )

    private fun currentOf(step: InteractiveFlowStep) =
        InteractiveFlowCurrentStep(step, InteractiveFlowStepPage.MfaTotpChallenge)

    @Test
    fun `prepareBack - Undoes the last step the end-user acted on, passing over those they did not`() =
        runTest {
            val signOut = PreparedUndo.Apply { it }
            handlerOf(SIGN_IN, undo = signOut)
            handlerOf(MFA_CHALLENGE)
            handlerOf(TOTP_CHALLENGE)

            val back = manager.prepareBack(
                session(SIGN_IN, MFA_CHALLENGE, TOTP_CHALLENGE),
                currentOf(TOTP_CHALLENGE),
                TOTP_CHALLENGE
            )

            assertEquals(PreparedBack.Undo(signOut), back)
        }

    @Test
    fun `prepareBack - Offers none across a step whose action changed the account`() = runTest {
        handlerOf(SIGN_IN, undo = PreparedUndo.Apply { it })
        handlerOf(TOTP_CHALLENGE, undo = PreparedUndo.Stop)
        handlerOf(CLAIMS)

        assertEquals(
            PreparedBack.None,
            manager.prepareBack(session(SIGN_IN, TOTP_CHALLENGE, CLAIMS), currentOf(CLAIMS), CLAIMS)
        )
    }

    @Test
    fun `prepareBack - Offers none from the first step of the session`() = runTest {
        handlerOf(SIGN_IN)
        handlerOf(CLAIMS)

        assertEquals(PreparedBack.None, manager.prepareBack(session(SIGN_IN, CLAIMS), currentOf(SIGN_IN), SIGN_IN))
    }

    @Test
    fun `prepareBack - Offers none where every step before the current one passes`() = runTest {
        handlerOf(SIGN_IN)
        handlerOf(CLAIMS)

        assertEquals(PreparedBack.None, manager.prepareBack(session(SIGN_IN, CLAIMS), currentOf(CLAIMS), CLAIMS))
    }

    @Test
    fun `prepareBack - Withdraws a gate the end-user's own action added rather than walking back`() =
        runTest {
            val withdrawal = PreparedUndo.Apply { it }
            handlerOf(PASSWORD_RESET, withdrawal = withdrawal)
            handlerOf(SIGN_IN)

            val back = manager.prepareBack(
                session(PASSWORD_RESET, SIGN_IN),
                currentOf(PASSWORD_RESET),
                PASSWORD_RESET
            )

            assertEquals(PreparedBack.Undo(withdrawal), back)
        }

    @Test
    fun `prepareBack - Offers none from a page the session no longer stands on`() = runTest {
        handlerOf(SIGN_IN, undo = PreparedUndo.Apply { it })
        handlerOf(TOTP_CHALLENGE, undo = PreparedUndo.Apply { it })
        handlerOf(CLAIMS)

        assertEquals(
            PreparedBack.None,
            manager.prepareBack(session(SIGN_IN, TOTP_CHALLENGE, CLAIMS), currentOf(CLAIMS), TOTP_CHALLENGE)
        )
    }

    @Test
    fun `prepareBack - Offers none on a session where every step has resolved`() = runTest {
        handlerOf(SIGN_IN, undo = PreparedUndo.Apply { it })
        handlerOf(CLAIMS)

        assertEquals(PreparedBack.None, manager.prepareBack(session(SIGN_IN, CLAIMS), null, CLAIMS))
    }

    @Test
    fun `prepareBack - Walks back from a settled step whose page is served beside the current one`() =
        runTest {
            val reopen = PreparedUndo.Apply { it }
            handlerOf(SIGN_IN)
            handlerOf(TOTP_CHALLENGE, undo = reopen)
            handlerOf(CLAIMS, servedBeside = setOf(CLAIMS_VALIDATION))
            handlerOf(CLAIMS_VALIDATION, undo = PreparedUndo.Apply { it })

            val back = manager.prepareBack(
                session(SIGN_IN, TOTP_CHALLENGE, CLAIMS, CLAIMS_VALIDATION),
                currentOf(CLAIMS_VALIDATION),
                CLAIMS
            )

            assertEquals(PreparedBack.Undo(reopen), back)
        }

    @Test
    fun `prepareBack - Offers a gate's withdrawal from its page served beside the current one`() =
        runTest {
            val withdrawal = PreparedUndo.Apply { it }
            handlerOf(PASSWORD_RESET, withdrawal = withdrawal, servedBeside = setOf(PASSWORD_RESET_VALIDATION))
            handlerOf(PASSWORD_RESET_VALIDATION)
            handlerOf(SIGN_IN)

            val back = manager.prepareBack(
                session(PASSWORD_RESET, PASSWORD_RESET_VALIDATION, SIGN_IN),
                currentOf(PASSWORD_RESET_VALIDATION),
                PASSWORD_RESET
            )

            assertEquals(PreparedBack.Undo(withdrawal), back)
        }

    @Test
    fun `goBack - Leads back to the current step, writing nothing, from a page of a step not reached yet`() =
        runTest {
            handlerOf(SIGN_IN, undo = PreparedUndo.Apply { error("Nothing is undone.") })
            handlerOf(MFA_CHALLENGE)
            handlerOf(TOTP_CHALLENGE, servedBeside = setOf(MFA_CHALLENGE))
            val session = session(SIGN_IN, MFA_CHALLENGE)

            assertEquals(PreparedBack.Stay, manager.prepareBack(session, currentOf(MFA_CHALLENGE), TOTP_CHALLENGE))
            assertSame(session, manager.goBack(session, currentOf(MFA_CHALLENGE), TOTP_CHALLENGE))
            coVerify(exactly = 0) { sessionManager.setReopenedStep(any(), any()) }
        }

    @Test
    fun `goBack - Unsets the step gone back to before, then applies the undo`() = runTest {
        val session = session(SIGN_IN, CLAIMS)
        val unset = mockk<OnGoingInteractiveFlowSession>()
        val undone = mockk<OnGoingInteractiveFlowSession>()
        handlerOf(SIGN_IN, undo = PreparedUndo.Apply { if (it === unset) undone else error("Not unset first.") })
        handlerOf(CLAIMS)
        coEvery { sessionManager.setReopenedStep(session, null) } returns unset

        assertSame(undone, manager.goBack(session, currentOf(CLAIMS), CLAIMS))
    }

    @Test
    fun `goBack - Answers the session as it is, writing nothing, where no back is offered`() = runTest {
        handlerOf(SIGN_IN)
        handlerOf(CLAIMS)
        val session = session(SIGN_IN, CLAIMS)

        assertSame(session, manager.goBack(session, currentOf(SIGN_IN), CLAIMS))
        coVerify(exactly = 0) { sessionManager.setReopenedStep(any(), any()) }
    }
}
