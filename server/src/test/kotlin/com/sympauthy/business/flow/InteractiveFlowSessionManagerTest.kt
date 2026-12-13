package com.sympauthy.business.flow

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.jwt.DecodedJwt
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.platform.telemetry.CustomSpanTracer
import com.sympauthy.platform.telemetry.FlowMetrics
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionManagerTest {

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var jwtManager: JwtManager

    @MockK
    lateinit var sessionRepository: InteractiveFlowSessionRepository

    @MockK
    lateinit var sessionMapper: InteractiveFlowSessionMapper

    @MockK
    lateinit var uncheckedAuthConfig: AuthConfig

    @SpyK
    var flowMetrics = FlowMetrics(OpenTelemetry.noop())

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var interactiveFlowSessionManager: InteractiveFlowSessionManager

    /**
     * Detail id of the exception thrown when a version-guarded update loses its compare-and-swap.
     */
    private val concurrentModificationDetailsId = "auth.interactive_flow_session.concurrent_modification"

    /**
     * Build an ongoing session at [version] carrying enough state to drive every mutation under test.
     */
    private fun ongoingSession(
        id: UUID = UUID.randomUUID(),
        version: Long = STARTING_VERSION,
        steps: List<InteractiveFlowStep> = listOf(InteractiveFlowStep.SIGN_IN),
        flowType: InteractiveFlowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        completedSteps: List<InteractiveFlowStep> = emptyList(),
        userId: UUID? = UUID.randomUUID(),
        mfaPassedDate: LocalDateTime? = null,
        reopenedStep: InteractiveFlowStep? = null,
        handBack: InteractiveFlowHandBack? = InteractiveFlowHandBack(
            uri = URI.create("https://client.example.com/callback"),
            type = InteractiveFlowRedirectType.AUTHORIZATION_CODE
        ),
    ) = OnGoingInteractiveFlowSession(
        id = id,
        steps = steps,
        flowType = flowType,
        initiatingClientId = null,
        uiLocales = emptyList(),
        flowId = "flow-id",
        expirationDate = LocalDateTime.now().plusHours(1),
        startedBy = null,
        passkeyUsable = null,
        handBack = handBack,
        sessionDate = LocalDateTime.now(),
        version = version,
        userId = userId,
        completedSteps = completedSteps,
        mfaPassedDate = mfaPassedDate,
        reopenedStep = reopenedStep,
    )

    @Test
    fun `verifyEncodedInternalState - Return failure when state is null`() = runTest {
        val result = interactiveFlowSessionManager.verifyEncodedInternalState(null)

        assertTrue(result is FailedVerifyEncodedStateResult)
        result as FailedVerifyEncodedStateResult
        assertEquals("auth.interactive_flow_session.validate.missing_state", result.detailsId)
    }

    @Test
    fun `verifyEncodedInternalState - Return failure when state is blank`() = runTest {
        val result = interactiveFlowSessionManager.verifyEncodedInternalState("   ")

        assertTrue(result is FailedVerifyEncodedStateResult)
        result as FailedVerifyEncodedStateResult
        assertEquals("auth.interactive_flow_session.validate.missing_state", result.detailsId)
    }

    @Test
    fun `verifyEncodedInternalState - Return failure when JWT signature is invalid`() = runTest {
        val state = "invalid.jwt.token"
        coEvery {
            jwtManager.decodeAndVerifyOrNull(InteractiveFlowSessionManager.STATE_KEY_NAME, state)
        } returns null

        val result = interactiveFlowSessionManager.verifyEncodedInternalState(state)

        assertTrue(result is FailedVerifyEncodedStateResult)
        result as FailedVerifyEncodedStateResult
        assertEquals("auth.interactive_flow_session.validate.wrong_signature", result.detailsId)
    }

    @Test
    fun `verifyEncodedInternalState - Return failure when JWT subject is not a valid UUID`() = runTest {
        val state = "valid.jwt.token"
        val jwt = DecodedJwt(id = null, subject = "not-a-uuid", keyId = null)
        coEvery {
            jwtManager.decodeAndVerifyOrNull(InteractiveFlowSessionManager.STATE_KEY_NAME, state)
        } returns jwt

        val result = interactiveFlowSessionManager.verifyEncodedInternalState(state)

        assertTrue(result is FailedVerifyEncodedStateResult)
        result as FailedVerifyEncodedStateResult
        assertEquals("auth.interactive_flow_session.validate.invalid_subject", result.detailsId)
    }

    @Test
    fun `verifyEncodedInternalState - Return failure when session is not found`() = runTest {
        val state = "valid.jwt.token"
        val sessionId = UUID.randomUUID()
        val jwt = DecodedJwt(id = null, subject = sessionId.toString(), keyId = null)
        coEvery {
            jwtManager.decodeAndVerifyOrNull(InteractiveFlowSessionManager.STATE_KEY_NAME, state)
        } returns jwt
        coEvery { sessionRepository.findById(sessionId) } returns null

        val result = interactiveFlowSessionManager.verifyEncodedInternalState(state)

        assertTrue(result is FailedVerifyEncodedStateResult)
        result as FailedVerifyEncodedStateResult
        assertEquals("auth.interactive_flow_session.validate.missing_session", result.detailsId)
    }

    @Test
    fun `verifyEncodedInternalState - Return success when state is valid`() = runTest {
        val state = "valid.jwt.token"
        val sessionId = UUID.randomUUID()
        val jwt = DecodedJwt(id = null, subject = sessionId.toString(), keyId = null)
        val entity = mockk<InteractiveFlowSessionEntity>()
        val session = mockk<OnGoingInteractiveFlowSession> {
            every { id } returns sessionId
            every { startedBy } returns null
        }
        coEvery {
            jwtManager.decodeAndVerifyOrNull(InteractiveFlowSessionManager.STATE_KEY_NAME, state)
        } returns jwt
        coEvery { sessionRepository.findById(sessionId) } returns entity
        every { sessionMapper.toInteractiveFlowSession(entity) } returns session

        val result = interactiveFlowSessionManager.verifyEncodedInternalState(state)

        assertTrue(result is SuccessVerifyEncodedStateResult)
        result as SuccessVerifyEncodedStateResult
        assertSame(session, result.session)
    }

    @Test
    fun `setAuthenticatedUserId - Persists the user and bumps the version`() = runTest {
        val session = ongoingSession(userId = null)
        val userId = UUID.randomUUID()
        coEvery {
            sessionRepository.updateUserId(session.id, userId, true, STARTING_VERSION)
        } returns 1

        val result = interactiveFlowSessionManager.setAuthenticatedUserId(session, userId, signedUp = true)

        assertEquals(userId, result.userId)
        assertTrue(result.signedUp)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `setAuthenticatedUserId - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(userId = null)
        val userId = UUID.randomUUID()
        coEvery {
            sessionRepository.updateUserId(session.id, userId, false, STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.setAuthenticatedUserId(session, userId)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
        assertFalse(exception.recoverable)
    }

    @Test
    fun `setMfaPassed - Persists the date and bumps the version`() = runTest {
        val session = ongoingSession()
        coEvery {
            sessionRepository.updateMfaPassedDate(session.id, any(), STARTING_VERSION)
        } returns 1

        val result = interactiveFlowSessionManager.setMfaPassed(session)

        assertTrue(result.mfaPassed)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `setMfaPassed - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession()
        coEvery {
            sessionRepository.updateMfaPassedDate(session.id, any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.setMfaPassed(session)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `setPasskeyUsable - Persists what the pages said and leaves the version`() = runTest {
        val session = ongoingSession()
        coEvery { sessionRepository.updatePasskeyUsable(session.id, false) } returns 1

        val result = interactiveFlowSessionManager.setPasskeyUsable(session, false) as OnGoingInteractiveFlowSession

        assertEquals(false, result.passkeyUsable)
        assertEquals(STARTING_VERSION, result.version)
    }

    @Test
    fun `setPasskeyUsable - Answers the session another request ended first, unchanged`() = runTest {
        val session = ongoingSession()
        val entity = mockk<InteractiveFlowSessionEntity>()
        val ended = mockk<CompletedInteractiveFlowSession>()
        coEvery { sessionRepository.updatePasskeyUsable(session.id, false) } returns 0
        coEvery { sessionRepository.findById(session.id) } returns entity
        every { sessionMapper.toInteractiveFlowSession(entity) } returns ended

        assertSame(ended, interactiveFlowSessionManager.setPasskeyUsable(session, false))
    }

    @Test
    fun `unsetAuthenticatedUserId - Unsets the user, the sign-up and the second factor, and bumps the version`() =
        runTest {
            val session = ongoingSession(mfaPassedDate = LocalDateTime.now())
            coEvery { sessionRepository.unsetUserId(session.id, STARTING_VERSION) } returns 1

            val result = interactiveFlowSessionManager.unsetAuthenticatedUserId(session)

            assertNull(result.userId)
            assertFalse(result.signedUp)
            assertFalse(result.mfaPassed)
            assertEquals(STARTING_VERSION + 1, result.version)
        }

    @Test
    fun `unsetAuthenticatedUserId - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession()
        coEvery { sessionRepository.unsetUserId(session.id, STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.unsetAuthenticatedUserId(session)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `unsetMfaPassed - Unsets the date and bumps the version`() = runTest {
        val session = ongoingSession(mfaPassedDate = LocalDateTime.now())
        coEvery { sessionRepository.unsetMfaPassedDate(session.id, STARTING_VERSION) } returns 1

        val result = interactiveFlowSessionManager.unsetMfaPassed(session)

        assertFalse(result.mfaPassed)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `unsetMfaPassed - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(mfaPassedDate = LocalDateTime.now())
        coEvery { sessionRepository.unsetMfaPassedDate(session.id, STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.unsetMfaPassed(session)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `setReopenedStep - Records the step by its name and bumps the version`() = runTest {
        val session = ongoingSession()
        coEvery {
            sessionRepository.updateReopenedStep(session.id, InteractiveFlowStep.CLAIMS.name, STARTING_VERSION)
        } returns 1

        val result = interactiveFlowSessionManager.setReopenedStep(session, InteractiveFlowStep.CLAIMS)

        assertEquals(InteractiveFlowStep.CLAIMS, result.reopenedStep)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `setReopenedStep - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession()
        coEvery { sessionRepository.updateReopenedStep(session.id, null, STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.setReopenedStep(session, null)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `clearReopenedStep - Unsets the step where it is the one the session records`() = runTest {
        val session = ongoingSession(reopenedStep = InteractiveFlowStep.CLAIMS)
        coEvery { sessionRepository.updateReopenedStep(session.id, null, STARTING_VERSION) } returns 1

        val result = interactiveFlowSessionManager.clearReopenedStep(session, InteractiveFlowStep.CLAIMS)

        assertNull(result.reopenedStep)
    }

    @Test
    fun `clearReopenedStep - Writes nothing where the session records another step or none`() = runTest {
        val session = ongoingSession(reopenedStep = InteractiveFlowStep.PASSWORD_RESET)

        assertSame(session, interactiveFlowSessionManager.clearReopenedStep(session, InteractiveFlowStep.CLAIMS))
        coVerify(exactly = 0) { sessionRepository.updateReopenedStep(any(), any(), any()) }
    }

    @Test
    fun `removeSteps - Takes the steps out of both lists in one write and bumps the version`() = runTest {
        val session = ongoingSession(
            steps = listOf(
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.TOTP_CHALLENGE,
                InteractiveFlowStep.CLAIMS
            ),
            completedSteps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE),
        )
        coEvery {
            sessionRepository.updateStepsAndCompletedSteps(
                session.id,
                match {
                    it.contentEquals(arrayOf(InteractiveFlowStep.SIGN_IN.name, InteractiveFlowStep.CLAIMS.name))
                },
                match { it.contentEquals(arrayOf(InteractiveFlowStep.SIGN_IN.name)) },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.removeSteps(
            session,
            listOf(InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.TOTP_CHALLENGE)
        )

        assertEquals(listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS), result.steps)
        assertEquals(listOf(InteractiveFlowStep.SIGN_IN), result.completedSteps)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `removeSteps - Writes nothing where the session carries none of the steps`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN))

        assertSame(session, interactiveFlowSessionManager.removeSteps(session, listOf(InteractiveFlowStep.CLAIMS)))
        coVerify(exactly = 0) { sessionRepository.updateStepsAndCompletedSteps(any(), any(), any(), any()) }
    }

    @Test
    fun `removeSteps - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS))
        coEvery {
            sessionRepository.updateStepsAndCompletedSteps(session.id, any(), any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.removeSteps(session, listOf(InteractiveFlowStep.CLAIMS))
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `insertStepAfter - Inserts right after the given step, persists the list and bumps the version`() = runTest {
        val session = ongoingSession(
            steps = listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            flowType = InteractiveFlowType.MFA_ENROLLMENT,
        )
        // Stub with the exact expected persisted names so reaching the assertion proves the right ordering was
        // saved: the inserted MFA_CHALLENGE lands right after REAUTHENTICATION, ahead of the trailing step.
        coEvery {
            sessionRepository.updateSteps(
                session.id,
                match {
                    it.contentEquals(
                        arrayOf(
                            InteractiveFlowStep.CONFIRM.name,
                            InteractiveFlowStep.REAUTHENTICATION.name,
                            InteractiveFlowStep.MFA_CHALLENGE.name,
                            InteractiveFlowStep.MFA_ENROLLMENT.name,
                        )
                    )
                },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.insertStepAfter(
            session,
            step = InteractiveFlowStep.MFA_CHALLENGE,
            afterStep = InteractiveFlowStep.REAUTHENTICATION,
        )

        assertEquals(
            listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.MFA_CHALLENGE,
                InteractiveFlowStep.MFA_ENROLLMENT,
            ),
            result.steps
        )
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `insertStepAfter - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN))
        coEvery {
            sessionRepository.updateSteps(session.id, any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.insertStepAfter(
                session,
                step = InteractiveFlowStep.MFA_CHALLENGE,
                afterStep = InteractiveFlowStep.SIGN_IN,
            )
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `prependSteps - Puts the steps first in the given order, in one write, and bumps the version`() =
        runTest {
            val session = ongoingSession(
                steps = listOf(InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStep.SIGN_IN)
            )
            val expected = listOf(
                InteractiveFlowStep.REAUTHENTICATION,
                InteractiveFlowStep.LINK_PROVIDER,
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.SIGN_IN,
            )
            coEvery {
                sessionRepository.updateSteps(
                    session.id,
                    match { it.contentEquals(expected.map(InteractiveFlowStep::name).toTypedArray()) },
                    STARTING_VERSION
                )
            } returns 1

            val result = interactiveFlowSessionManager.prependSteps(
                session,
                listOf(InteractiveFlowStep.REAUTHENTICATION, InteractiveFlowStep.LINK_PROVIDER)
            )

            assertEquals(expected, result.steps)
            assertEquals(STARTING_VERSION + 1, result.version)
            coVerify(exactly = 1) { sessionRepository.updateSteps(any(), any(), any()) }
        }

    @Test
    fun `prependSteps - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN))
        coEvery {
            sessionRepository.updateSteps(session.id, any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.prependSteps(session, listOf(InteractiveFlowStep.REAUTHENTICATION))
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `insertStepsBefore - Inserts the steps right before the given one in the given order, in one write`() =
        runTest {
            val session = ongoingSession(
                steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS)
            )
            val expected = listOf(
                InteractiveFlowStep.CONFIRM,
                InteractiveFlowStep.PASSWORD_RESET,
                InteractiveFlowStep.PASSWORD_RESET_VALIDATION,
                InteractiveFlowStep.SIGN_IN,
                InteractiveFlowStep.CLAIMS,
            )
            coEvery {
                sessionRepository.updateSteps(
                    session.id,
                    match { it.contentEquals(expected.map(InteractiveFlowStep::name).toTypedArray()) },
                    STARTING_VERSION
                )
            } returns 1

            val result = interactiveFlowSessionManager.insertStepsBefore(
                session,
                steps = listOf(InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStep.PASSWORD_RESET_VALIDATION),
                beforeStep = InteractiveFlowStep.SIGN_IN,
            )

            assertEquals(expected, result.steps)
            assertEquals(STARTING_VERSION + 1, result.version)
            coVerify(exactly = 1) { sessionRepository.updateSteps(any(), any(), any()) }
        }

    @Test
    fun `insertStepsBefore - Prepends the steps where the given one is absent`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.CLAIMS))
        val expected = listOf(InteractiveFlowStep.PASSWORD_RESET, InteractiveFlowStep.CLAIMS)
        coEvery {
            sessionRepository.updateSteps(
                session.id,
                match { it.contentEquals(expected.map(InteractiveFlowStep::name).toTypedArray()) },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.insertStepsBefore(
            session,
            steps = listOf(InteractiveFlowStep.PASSWORD_RESET),
            beforeStep = InteractiveFlowStep.SIGN_IN,
        )

        assertEquals(expected, result.steps)
    }

    @Test
    fun `insertStepsBefore - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN))
        coEvery {
            sessionRepository.updateSteps(session.id, any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.insertStepsBefore(
                session,
                steps = listOf(InteractiveFlowStep.PASSWORD_RESET),
                beforeStep = InteractiveFlowStep.SIGN_IN,
            )
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `insertStepIfMissingAfter - Inserts the step right after the given one where it is missing`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.CLAIMS)
        )
        val expected = listOf(
            InteractiveFlowStep.SIGN_IN,
            InteractiveFlowStep.MFA_CHALLENGE,
            InteractiveFlowStep.TOTP_CHALLENGE,
            InteractiveFlowStep.CLAIMS,
        )
        coEvery {
            sessionRepository.updateSteps(
                session.id,
                match { it.contentEquals(expected.map(InteractiveFlowStep::name).toTypedArray()) },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.insertStepIfMissingAfter(
            session,
            step = InteractiveFlowStep.TOTP_CHALLENGE,
            afterStep = InteractiveFlowStep.MFA_CHALLENGE,
        )

        assertEquals(expected, result.steps)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `passMethodStep - Puts the method step after its selection, then passes the second factor`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE))
        coEvery { sessionRepository.updateSteps(session.id, any(), STARTING_VERSION) } returns 1
        coEvery { sessionRepository.updateMfaPassedDate(session.id, any(), STARTING_VERSION + 1) } returns 1

        val result = interactiveFlowSessionManager.passMethodStep(
            session,
            methodStep = InteractiveFlowStep.TOTP_CHALLENGE,
            selectionStep = InteractiveFlowStep.MFA_CHALLENGE
        )

        assertEquals(
            listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.TOTP_CHALLENGE),
            result.steps
        )
        assertTrue(result.mfaPassed)
        assertEquals(STARTING_VERSION + 2, result.version)
    }

    @Test
    fun `passMethodStep - Keeps the moment a session already passed the second factor`() = runTest {
        val firstPassed = LocalDateTime.now().minusMinutes(5)
        val session = ongoingSession(
            steps = listOf(
                InteractiveFlowStep.MFA_ENROLLMENT,
                InteractiveFlowStep.TOTP_ENROLLMENT,
                InteractiveFlowStep.PASSKEY_ENROLLMENT
            ),
            mfaPassedDate = firstPassed
        )

        val result = interactiveFlowSessionManager.passMethodStep(
            session,
            methodStep = InteractiveFlowStep.PASSKEY_ENROLLMENT,
            selectionStep = InteractiveFlowStep.MFA_ENROLLMENT
        )

        assertSame(session, result)
        coVerify(exactly = 0) { sessionRepository.updateMfaPassedDate(any(), any(), any()) }
    }

    @Test
    fun `insertStepIfMissingAfter - Writes nothing where the step is already on the session`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.TOTP_CHALLENGE)
        )

        val result = interactiveFlowSessionManager.insertStepIfMissingAfter(
            session,
            step = InteractiveFlowStep.TOTP_CHALLENGE,
            afterStep = InteractiveFlowStep.MFA_CHALLENGE,
        )

        assertSame(session, result)
        coVerify(exactly = 0) { sessionRepository.updateSteps(any(), any(), any()) }
    }

    @Test
    fun `insertStepIfMissingAfter - Writes nothing where the step it follows is not on the session`() = runTest {
        val session = ongoingSession(steps = listOf(InteractiveFlowStep.SIGN_IN))

        val result = interactiveFlowSessionManager.insertStepIfMissingAfter(
            session,
            step = InteractiveFlowStep.TOTP_CHALLENGE,
            afterStep = InteractiveFlowStep.MFA_CHALLENGE,
        )

        assertSame(session, result)
        coVerify(exactly = 0) { sessionRepository.updateSteps(any(), any(), any()) }
    }

    @Test
    fun `markStepAsCompleted - Records the step, bumps the version and stays ongoing`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
        )
        // Stub with the exact expected persisted names so reaching the assertion proves the right list was saved.
        coEvery {
            sessionRepository.updateCompletedSteps(
                session.id,
                match { it.contentEquals(arrayOf(InteractiveFlowStep.CONFIRM.name)) },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM)

        assertEquals(listOf(InteractiveFlowStep.CONFIRM), result.completedSteps)
        assertEquals(STARTING_VERSION + 1, result.version)
        // Bookkeeping only: the session must not be completed even though a step was recorded.
        coVerify(exactly = 0) { sessionRepository.updateCompleteDate(any(), any(), any()) }
    }

    /** The engine marks every resolved step on every advance; a write here is a race between two requests. */
    @Test
    fun `markStepAsCompleted - Writes nothing for a step already recorded`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
            completedSteps = listOf(InteractiveFlowStep.CONFIRM),
        )

        val result = interactiveFlowSessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM)

        assertSame(session, result)
        coVerify(exactly = 0) { sessionRepository.updateCompletedSteps(any(), any(), any()) }
    }

    @Test
    fun `markStepAsCompleted - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
        )
        coEvery {
            sessionRepository.updateCompletedSteps(session.id, any(), STARTING_VERSION)
        } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markStepAsCompleted(session, InteractiveFlowStep.CONFIRM)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `markStepAsIncomplete - Takes the step out of the record and bumps the version`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
            completedSteps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
        )
        coEvery {
            sessionRepository.updateCompletedSteps(
                session.id,
                match { it.contentEquals(arrayOf(InteractiveFlowStep.SIGN_IN.name)) },
                STARTING_VERSION
            )
        } returns 1

        val result = interactiveFlowSessionManager.markStepAsIncomplete(session, InteractiveFlowStep.CLAIMS)

        assertEquals(listOf(InteractiveFlowStep.SIGN_IN), result.completedSteps)
        assertEquals(STARTING_VERSION + 1, result.version)
    }

    @Test
    fun `markStepAsIncomplete - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
            completedSteps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.CLAIMS),
        )
        coEvery { sessionRepository.updateCompletedSteps(session.id, any(), STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markStepAsIncomplete(session, InteractiveFlowStep.CLAIMS)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `markAsCompleted - Persists the complete date and returns a completed session`() = runTest {
        val userId = UUID.randomUUID()
        val session = ongoingSession(
            steps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE),
            completedSteps = listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE),
            userId = userId,
        )
        coEvery { sessionRepository.updateCompleteDate(session.id, any(), STARTING_VERSION) } returns 1

        val result = interactiveFlowSessionManager.markAsCompleted(session)

        assertEquals(userId, result.userId)
        assertEquals(
            listOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.MFA_CHALLENGE),
            result.completedSteps
        )
        assertEquals(session.handBack, result.handBack)
    }

    @Test
    fun `markAsCompleted - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(userId = UUID.randomUUID())
        coEvery { sessionRepository.updateCompleteDate(session.id, any(), STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markAsCompleted(session)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `markAsCancelled - Persists the cancel date and returns a cancelled session`() = runTest {
        val userId = UUID.randomUUID()
        val session = ongoingSession(userId = userId)
        coEvery { sessionRepository.updateCancelDate(session.id, any(), STARTING_VERSION) } returns 1

        val result = interactiveFlowSessionManager.markAsCancelled(session)

        assertEquals(session.id, result.id)
        assertEquals(userId, result.userId)
        assertEquals(session.handBack, result.handBack)
    }

    @Test
    fun `markAsCancelled - Fails with a concurrent modification when the version is stale`() = runTest {
        val session = ongoingSession(userId = UUID.randomUUID())
        coEvery { sessionRepository.updateCancelDate(session.id, any(), STARTING_VERSION) } returns 0

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markAsCancelled(session)
        }
        assertEquals(concurrentModificationDetailsId, exception.detailsId)
    }

    @Test
    fun `markAsCompleted - Refuses a session with nowhere to hand the end-user back to before writing`() = runTest {
        val session = ongoingSession(userId = UUID.randomUUID(), handBack = null)

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markAsCompleted(session)
        }
        assertEquals("auth.interactive_flow_session.complete.missing_redirect", exception.detailsId)
        coVerify(exactly = 0) { sessionRepository.updateCompleteDate(any(), any(), any()) }
    }

    @Test
    fun `markAsCancelled - Refuses a session with nowhere to hand the end-user back to before writing`() = runTest {
        val session = ongoingSession(userId = UUID.randomUUID(), handBack = null)

        val exception = assertThrows<BusinessException> {
            interactiveFlowSessionManager.markAsCancelled(session)
        }
        assertEquals("auth.interactive_flow_session.cancel.missing_redirect", exception.detailsId)
        coVerify(exactly = 0) { sessionRepository.updateCancelDate(any(), any(), any()) }
    }

    @Test
    fun `markAsFailedIfNotRecoverable - Leaves a recoverable error ongoing without persisting`() = runTest {
        val session = ongoingSession()
        val recoverable = recoverableBusinessExceptionOf("some.detail", "some.description")

        val result = interactiveFlowSessionManager.markAsFailedIfNotRecoverable(session, recoverable)

        assertSame(session, result)
        coVerify(exactly = 0) { sessionRepository.failIfOngoing(any()) }
        coVerify(exactly = 0) { sessionRepository.updateError(any(), any(), any(), any(), any()) }
    }

    @Test
    @Suppress("MaxLineLength")
    fun `markAsFailedIfNotRecoverable - Fails an ongoing session even when it advanced its own version first`() = runTest {
        // The failing request has usually already bumped the version before hitting the error, so the guard
        // is on "still ongoing" (failIfOngoing), not the remembered version: an ongoing session is failed.
        val session = ongoingSession()
        val error = businessExceptionOf("some.detail")
        coEvery { sessionRepository.failIfOngoing(session.id) } returns 1
        coEvery { sessionRepository.updateError(session.id, any(), "some.detail", null, any()) } just Runs

        val result = interactiveFlowSessionManager.markAsFailedIfNotRecoverable(session, error)

        assertTrue(result is FailedInteractiveFlowSession)
        result as FailedInteractiveFlowSession
        assertEquals("some.detail", result.errorDetailsId)
    }

    @Test
    @Suppress("MaxLineLength")
    fun `markAsFailedIfNotRecoverable - Skips the write when the session is already terminal and still returns failed`() = runTest {
        val session = ongoingSession()
        val error = businessExceptionOf("some.detail")
        // A concurrent request already drove the session to a terminal state: the guard affects 0 rows, so
        // the error write must be skipped (no clobber) while this request is still routed to the error page.
        coEvery { sessionRepository.failIfOngoing(session.id) } returns 0

        val result = interactiveFlowSessionManager.markAsFailedIfNotRecoverable(session, error)

        assertTrue(result is FailedInteractiveFlowSession)
        result as FailedInteractiveFlowSession
        assertEquals("some.detail", result.errorDetailsId)
        coVerify(exactly = 0) { sessionRepository.updateError(any(), any(), any(), any(), any()) }
    }

    companion object {
        /**
         * Non-zero starting version so a `+ 1` bump on success is a meaningful assertion.
         */
        private const val STARTING_VERSION = 3L
    }
}
