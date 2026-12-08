package com.sympauthy.business.collection

import com.sympauthy.api.criteriaOf
import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowEngine
import com.sympauthy.business.flow.InteractiveFlowHandlerRegistry
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowSessionMapper
import com.sympauthy.business.flow.InteractiveFlowSessionSecurityContextMapper
import com.sympauthy.business.flow.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepStatus
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.InteractiveFlowTypeHandler
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.SIGN_IN_ANY_ACCOUNT
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserStatus
import com.sympauthy.business.user.UserWithIdentifierClaims
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.flow.InteractiveFlowSessionSecurityContextEntity
import com.sympauthy.data.flow.InteractiveFlowSessionSecurityContextRepository
import com.sympauthy.platform.health.ConditionMonitor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionCollectionManagerTest {

    companion object {
        private val NOW: LocalDateTime = LocalDateTime.now()
    }

    @MockK
    lateinit var sessionRepository: InteractiveFlowSessionRepository

    @MockK
    lateinit var securityContextRepository: InteractiveFlowSessionSecurityContextRepository

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var engine: InteractiveFlowEngine

    @MockK
    lateinit var handlerRegistry: InteractiveFlowHandlerRegistry

    @MockK
    lateinit var clientManager: ClientManager

    private val sessionMapper: InteractiveFlowSessionMapper =
        InteractiveFlowSessionMapper()

    private val securityContextMapper: InteractiveFlowSessionSecurityContextMapper =
        InteractiveFlowSessionSecurityContextMapper()

    @SpyK
    var conditionMonitor: ConditionMonitor = ConditionMonitor()

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionCollectionManager

    private val handedToHandlers = mutableListOf<InteractiveFlowSession>()

    private val handedToTypeHandler = mutableListOf<InteractiveFlowSession>()

    private val knownUsers = mutableMapOf<UUID, UserWithIdentifierClaims>()

    @Test
    fun `listSessions - Reports a session that completed and has since expired as completed`() = runTest {
        givenSessions(
            entity(
                userId = UUID.randomUUID(),
                completeDate = NOW.minusMinutes(40),
                expirationDate = NOW.minusMinutes(10)
            )
        )
        givenNoObservation()

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(InteractiveFlowSessionStatus.COMPLETED, page.items.single().status)
    }

    @Test
    fun `listSessions - Reports a session that was ongoing at its expiration as expired`() = runTest {
        givenSessions(entity(expirationDate = NOW.minusMinutes(10)))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.SIGN_IN, firstArg()) }

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(InteractiveFlowSessionStatus.EXPIRED, page.items.single().status)
    }

    @Test
    fun `listSessions - Answers which step an expired session stalled on`() = runTest {
        givenSessions(entity(expirationDate = NOW.minusMinutes(10)))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.SIGN_IN, firstArg()) }

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(InteractiveFlowStep.SIGN_IN, page.items.single().currentStep)
    }

    @Test
    fun `listSessions - Walks no step for a terminal session`() = runTest {
        // engine is left unstubbed: reaching the assertion proves the walk was never run.
        givenSessions(entity(cancelDate = NOW.minusMinutes(1), redirectType = "PLAIN"))
        givenNoObservation()

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertNull(page.items.single().currentStep)
    }

    @Test
    fun `listSessions - Reports no current step for a row whose walk refuses to answer`() = runTest {
        // A session whose client the configuration has since dropped, or whose attached record is gone: the
        // engine refuses to advance it, and one such row must not take down the page the others are on.
        assertOneRefusedWalkLeavesThePageStanding(businessExceptionOf("client.invalid_client_id"))
    }

    @Test
    fun `listSessions - Reports no current step when the walk reaches a configuration that will not parse`() =
        runTest {
            // Not a BusinessException, and not sharing a supertype with one: the walk reads the clients and
            // the claims through the configuration, and enumerating what it can throw is what gets this wrong.
            assertOneRefusedWalkLeavesThePageStanding(configExceptionOf("clients", "config.clients.invalid"))
        }

    private suspend fun assertOneRefusedWalkLeavesThePageStanding(failure: Throwable) {
        val refused = entity(sessionDate = NOW.minusMinutes(5))
        val walkable = entity(sessionDate = NOW.minusMinutes(1))
        givenSessions(refused, walkable)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(match { it.id == refused.id }) } throws failure
        coEvery { engine.currentStepOrNull(match { it.id == walkable.id }) } answers
            { currentAt(InteractiveFlowStep.SIGN_IN, firstArg()) }

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(listOf(refused.id, walkable.id), page.items.map { it.id })
        assertNull(page.items.first().currentStep)
        assertEquals(InteractiveFlowStep.SIGN_IN, page.items.last().currentStep)
    }

    @Test
    fun `listSessions - Lets a cancellation travel on rather than reporting no current step`() = runTest {
        givenSessions(entity())
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } throws CancellationException("the caller went away")

        assertThrows<CancellationException> {
            manager.listSessions(criteriaOf(), PageParams(0, 20))
        }
    }

    @Test
    fun `listSessions - Builds the sealed session for the page and not for everything the criteria kept`() =
        runTest {
            // The off-page row was cancelled with nowhere to hand the person back to, which only the sealed
            // session reads, so building it would throw. Reaching the assertion is proof that only the page's
            // row was built.
            val onPage = entity(sessionDate = NOW.minusMinutes(5))
            val offPage = entity(sessionDate = NOW.minusMinutes(1), cancelDate = NOW.minusMinutes(1))
            givenSessions(onPage, offPage)
            givenNoObservation()
            coEvery { engine.currentStepOrNull(any()) } returns null

            val page = manager.listSessions(criteriaOf(), PageParams(0, 1))

            assertEquals(listOf(onPage.id), page.items.map { it.id })
        }

    @Test
    fun `listSessions - Matches q against the observed address`() = runTest {
        val matching = entity(sessionDate = NOW.minusMinutes(3))
        val other = entity(sessionDate = NOW.minusMinutes(2))
        givenSessions(matching, other)
        givenObservations(observation(matching.id!!, ip = "203.0.113.9"))
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(query = "113."), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Matches q against the observed user agent, ignoring case`() = runTest {
        val matching = entity()
        givenSessions(matching, entity())
        givenObservations(observation(matching.id!!, userAgent = "Mozilla/5.0 Mobile Safari"))
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(query = "mobile safari"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Matches q against the initiating client`() = runTest {
        val matching = entity(initiatingClientId = "web-app")
        givenSessions(matching, entity(initiatingClientId = "mobile-app"))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(query = "web"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Names the client of each session, by its display name where it has one`() = runTest {
        val webApp = entity(initiatingClientId = "web-app", sessionDate = NOW.minusMinutes(3))
        val mobileApp = entity(initiatingClientId = "mobile-app", sessionDate = NOW.minusMinutes(2))
        val noClient = entity(initiatingClientId = null, sessionDate = NOW.minusMinutes(1))
        givenSessions(webApp, mobileApp, noClient)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(
            listOf(ClientReference("web-app", "Web app"), ClientReference("mobile-app", null), null),
            page.items.map { it.initiatingClient }
        )
    }

    @Test
    fun `listSessions - Keeps only the sessions the status names`() = runTest {
        // engine is left unstubbed: the ongoing session is dropped by the filter, so the walk never runs.
        val cancelled = entity(cancelDate = NOW.minusMinutes(1), redirectType = "PLAIN")
        givenSessions(cancelled, entity())
        givenNoObservation()

        val page = manager.listSessions(criteriaOf("status" to "cancelled"), PageParams(0, 20))

        assertEquals(listOf(cancelled.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Keeps only the sessions the client names`() = runTest {
        val matching = entity(initiatingClientId = "web-app")
        givenSessions(matching, entity(initiatingClientId = null))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf("client" to "web-app"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Keeps the sessions of a client the configuration no longer declares`() = runTest {
        val matching = entity(initiatingClientId = "legacy")
        givenSessions(matching, entity(initiatingClientId = "web-app"))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf("client" to "legacy"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Orders by the date the session started, oldest first`() = runTest {
        val older = entity(sessionDate = NOW.minusMinutes(5))
        val newer = entity(sessionDate = NOW.minusMinutes(1))
        givenSessions(newer, older)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(listOf(older.id, newer.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Reverses the date under desc and leaves the tiebreak ascending`() = runTest {
        val sameDate = NOW.minusMinutes(5)
        val first = entity(id = UUID.fromString("00000000-0000-0000-0000-000000000001"), sessionDate = sameDate)
        val second = entity(id = UUID.fromString("00000000-0000-0000-0000-000000000002"), sessionDate = sameDate)
        val newer = entity(sessionDate = NOW.minusMinutes(1))
        givenSessions(first, second, newer)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(sort = "-session_date"), PageParams(0, 20))

        assertEquals(listOf(newer.id, first.id, second.id), page.items.map { it.id })
    }

    @Test
    fun `listSessions - Reads the users of the published page and not of everything the criteria kept`() =
        runTest {
            val onPage = entity(userId = UUID.randomUUID(), sessionDate = NOW.minusMinutes(5))
            val offPage = entity(userId = UUID.randomUUID(), sessionDate = NOW.minusMinutes(1))
            givenSessions(onPage, offPage)
            givenNoObservation()
            coEvery { engine.currentStepOrNull(any()) } returns null

            manager.listSessions(criteriaOf(), PageParams(0, 1))

            coVerify(exactly = 1) { collectedClaimManager.listUsersWithIdentifierClaims(listOf(onPage.userId!!)) }
        }

    @Test
    fun `listSessions - Keeps signed up on a session whose account the read does not answer`() = runTest {
        givenSessions(entity(userId = UUID.randomUUID(), signedUp = true))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val row = manager.listSessions(criteriaOf(), PageParams(0, 20)).items.single()

        assertNull(row.user)
        assertTrue(row.signedUp)
    }

    @Test
    fun `listSessions - Names the account with its identifier claims`() = runTest {
        val userId = UUID.randomUUID()
        givenSessions(entity(userId = userId))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null
        givenUser(userId, "someone@example.com")

        val row = manager.listSessions(criteriaOf(), PageParams(0, 20)).items.single()

        assertEquals(userId, row.user?.user?.id)
        assertEquals(listOf("someone@example.com"), row.user?.identifierClaims?.map { it.value })
    }

    @Test
    fun `listSessions - Publishes the observed address and user agent`() = runTest {
        val session = entity()
        givenSessions(session)
        givenObservations(observation(session.id!!, ip = "203.0.113.9", userAgent = "Mozilla/5.0"))
        coEvery { engine.currentStepOrNull(any()) } returns null

        val row = manager.listSessions(criteriaOf(), PageParams(0, 20)).items.single()

        assertEquals("203.0.113.9", row.securityContext?.ip)
        assertEquals("Mozilla/5.0", row.securityContext?.userAgent)
    }

    /** A session driven from two places is one row, and the row says where it was last driven from. */
    @Test
    fun `listSessions - Publishes the place the session was last driven from`() = runTest {
        val session = entity()
        givenSessions(session)
        givenObservations(
            observation(session.id!!, ip = "203.0.113.9", lastSeenDate = NOW.minusMinutes(5)),
            observation(session.id!!, ip = "198.51.100.4", lastSeenDate = NOW)
        )
        coEvery { engine.currentStepOrNull(any()) } returns null

        val row = manager.listSessions(criteriaOf(), PageParams(0, 20)).items.single()

        assertEquals("198.51.100.4", row.securityContext?.ip)
    }

    /** An operator searching for an address finds the session it appeared in, latest place or not. */
    @Test
    fun `listSessions - Matches q against every place the session was driven from`() = runTest {
        val matching = entity()
        givenSessions(matching, entity())
        givenObservations(
            observation(matching.id!!, ip = "203.0.113.9", lastSeenDate = NOW.minusMinutes(5)),
            observation(matching.id!!, ip = "198.51.100.4", lastSeenDate = NOW)
        )
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(query = "203.0.113.9"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `findSessionOrNull - Returns null when no session holds the identifier`() = runTest {
        val id = UUID.randomUUID()
        coEvery { sessionRepository.findById(id) } returns null

        assertNull(manager.findSessionOrNull(id))
    }

    @Test
    fun `findSessionOrNull - Names the client the session was started for`() = runTest {
        val session = entity(initiatingClientId = "web-app")
        givenDetailReads(session)
        coEvery { clientManager.getClientReference("web-app") } returns ClientReference("web-app", "Web app")
        coEvery { engine.currentStepOrNull(any()) } returns null

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(ClientReference("web-app", "Web app"), detail?.initiatingClient)
    }

    @Test
    fun `findSessionOrNull - Marks each step completed, current or pending`() = runTest {
        val session = entity(
            steps = arrayOf("CONFIRM", "REAUTHENTICATION", "LINK_PROVIDER"),
            completedSteps = arrayOf("CONFIRM"),
            flowType = "LINK_PROVIDER"
        )
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } answers {
            currentAt(InteractiveFlowStep.REAUTHENTICATION, firstArg())
        }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(
            listOf(
                InteractiveFlowStepStatus.COMPLETED,
                InteractiveFlowStepStatus.CURRENT,
                InteractiveFlowStepStatus.PENDING
            ),
            detail?.steps?.map { it.status }
        )
    }

    @Test
    fun `findSessionOrNull - Lists the follow-up the session stands on before any request persisted it`() = runTest {
        val session = entity(steps = arrayOf("SIGN_IN", "CLAIMS"), userId = UUID.randomUUID())
        givenDetailReads(session)
        val mfaHandler = mockk<InteractiveFlowStepHandler>()
        coEvery { mfaHandler.debugInformation(any()) } returns emptyList()
        every { handlerRegistry.getForStep(InteractiveFlowStep.MFA_CHALLENGE) } returns mfaHandler
        coEvery { engine.currentStepOrNull(any()) } answers {
            currentAt(
                InteractiveFlowStep.MFA_CHALLENGE,
                firstArg<OnGoingInteractiveFlowSession>()
                    .withStepCompleted(InteractiveFlowStep.SIGN_IN)
                    .withStepInsertedAfter(InteractiveFlowStep.MFA_CHALLENGE, InteractiveFlowStep.SIGN_IN)
            )
        }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(
            listOf(
                InteractiveFlowStep.SIGN_IN to InteractiveFlowStepStatus.COMPLETED,
                InteractiveFlowStep.MFA_CHALLENGE to InteractiveFlowStepStatus.CURRENT,
                InteractiveFlowStep.CLAIMS to InteractiveFlowStepStatus.PENDING
            ),
            detail?.steps?.map { it.step to it.status }
        )
    }

    @Test
    fun `findSessionOrNull - Marks current a step recorded completed that needs its page again`() = runTest {
        val session = entity(
            steps = arrayOf("SIGN_IN", "CLAIMS", "CLAIMS_VALIDATION"),
            completedSteps = arrayOf("SIGN_IN", "CLAIMS")
        )
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.CLAIMS, firstArg()) }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(
            listOf(
                InteractiveFlowStepStatus.COMPLETED,
                InteractiveFlowStepStatus.CURRENT,
                InteractiveFlowStepStatus.PENDING
            ),
            detail?.steps?.map { it.status }
        )
    }

    /** What a reader opens a stalled session for is where it is being driven from now. */
    @Test
    fun `listSecurityContexts - Answers the places the session holds, the one seen most recently first`() =
        runTest {
            val session = entity()
            coEvery { securityContextRepository.findBySessionId(session.id!!) } returns listOf(
                observation(session.id!!, ip = "203.0.113.9", lastSeenDate = NOW.minusMinutes(5)),
                observation(session.id!!, ip = "198.51.100.4", lastSeenDate = NOW)
            )

            val page = manager.listSecurityContexts(modelOf(session), placeCriteria(), PageParams(0, 20))

            assertEquals(listOf("198.51.100.4", "203.0.113.9"), page.items?.map { it.ip })
            assertEquals(2, page.total)
        }

    /** Two places last seen at once still order the same way twice, so a walk cannot repeat one. */
    @Test
    fun `listSecurityContexts - Orders places seen at the same moment by address and user agent`() =
        runTest {
            val session = entity()
            coEvery { securityContextRepository.findBySessionId(session.id!!) } returns listOf(
                observation(session.id!!, ip = "198.51.100.4", userAgent = "b"),
                observation(session.id!!, ip = "198.51.100.4", userAgent = "a"),
                observation(session.id!!, ip = "127.0.0.1", userAgent = null)
            )

            val page = manager.listSecurityContexts(modelOf(session), placeCriteria(), PageParams(0, 20))

            assertEquals(
                listOf("127.0.0.1" to null, "198.51.100.4" to "a", "198.51.100.4" to "b"),
                page.items?.map { it.ip to it.userAgent }
            )
        }

    @Test
    fun `listSecurityContexts - Answers a page of the places the caller asked for`() = runTest {
        val session = entity()
        coEvery { securityContextRepository.findBySessionId(session.id!!) } returns listOf(
            observation(session.id!!, ip = "203.0.113.9", lastSeenDate = NOW.minusMinutes(5)),
            observation(session.id!!, ip = "198.51.100.4", lastSeenDate = NOW)
        )

        val page = manager.listSecurityContexts(modelOf(session), placeCriteria(), PageParams(1, 1))

        assertEquals(listOf("203.0.113.9"), page.items?.map { it.ip })
        assertEquals(2, page.total)
    }

    /** A session that was driven from nowhere it could record is not a session that is gone. */
    @Test
    fun `listSecurityContexts - Answers an empty page where the session holds no place`() = runTest {
        val session = entity()
        coEvery { securityContextRepository.findBySessionId(session.id!!) } returns emptyList()

        val page = manager.listSecurityContexts(modelOf(session), placeCriteria(), PageParams(0, 20))

        assertEquals(emptyList<String>(), page.items?.map { it.ip })
        assertEquals(0, page.total)
    }

    /** The model of the session [entity] holds, as the caller that resolved it hands it over. */
    private fun modelOf(entity: InteractiveFlowSessionEntity): InteractiveFlowSession = mockk {
        every { id } returns entity.id!!
    }

    @Test
    fun `findSessionOrNull - Reads the completed steps of a failed session from its row`() = runTest {
        val session = entity(
            steps = arrayOf("CONFIRM", "MFA_ENROLLMENT"),
            completedSteps = arrayOf("CONFIRM"),
            flowType = "MFA_ENROLLMENT",
            errorDate = NOW.minusMinutes(1),
            errorDetailsId = "some.error"
        )
        givenDetailReads(session)

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(InteractiveFlowSessionStatus.FAILED, detail?.status)
        assertEquals(
            listOf(InteractiveFlowStepStatus.COMPLETED, InteractiveFlowStepStatus.PENDING),
            detail?.steps?.map { it.status }
        )
        assertEquals("some.error", detail?.errorDetailsId)
    }

    @Test
    fun `findSessionOrNull - Asks each step's handler what it has to say`() = runTest {
        val session = entity(steps = arrayOf("CONFIRM", "MFA_ENROLLMENT"), flowType = "MFA_ENROLLMENT")
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.CONFIRM, firstArg()) }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(
            listOf(
                listOf(DebugInformation.Text("said_by_confirm", "yes")),
                listOf(DebugInformation.Text("said_by_mfa_enrollment", "yes"))
            ),
            detail?.steps?.map { it.debugInformation }
        )
    }

    @Test
    fun `findSessionOrNull - Hands an expired session to the handlers as an ongoing one`() = runTest {
        val session = entity(userId = UUID.randomUUID(), expirationDate = NOW.minusMinutes(10))
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } returns null

        manager.findSessionOrNull(session.id!!)

        val handed = handedToHandlers.single()
        assertTrue(handed is OnGoingInteractiveFlowSession, "an expired session is walked as an ongoing one")
        assertEquals(session.userId, (handed as OnGoingInteractiveFlowSession).userId)
        assertTrue(handedToTypeHandler.single() is OnGoingInteractiveFlowSession, "and described as one by its type")
    }

    @Test
    fun `findSessionOrNull - Answers an expired session with the failure it was routed on`() = runTest {
        val session = entity(expirationDate = NOW.minusMinutes(10))
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } returns null

        val detail = manager.findSessionOrNull(session.id!!)

        // The projection the flow routes the person with, which is what the page has to agree with
        // rather than a second spelling of the same three values.
        val routed = sessionMapper.toExpiredInteractiveFlowSession(session)
        assertEquals(InteractiveFlowSessionStatus.EXPIRED, detail?.status)
        assertEquals(routed.errorDetailsId, detail?.errorDetailsId)
        assertEquals(routed.errorDescriptionId, detail?.errorDescriptionId)
        assertEquals(routed.errorValues, detail?.errorValues)
    }

    @Test
    fun `findSessionOrNull - Keeps the failure of a session that failed before its expiration passed`() = runTest {
        val session = entity(
            expirationDate = NOW.minusMinutes(10),
            errorDate = NOW.minusMinutes(20),
            errorDetailsId = "some.error"
        )
        givenDetailReads(session)

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(InteractiveFlowSessionStatus.FAILED, detail?.status)
        assertEquals("some.error", detail?.errorDetailsId)
        assertNull(detail?.errorValues)
    }

    @Test
    fun `findSessionOrNull - Carries no failure for a session that is still ongoing`() = runTest {
        val session = entity()
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.SIGN_IN, firstArg()) }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(InteractiveFlowSessionStatus.ONGOING, detail?.status)
        assertNull(detail?.errorDetailsId)
        assertNull(detail?.errorDescriptionId)
        assertNull(detail?.errorValues)
    }
    @Test
    fun `listSessions - Publishes the type of flow each session runs`() = runTest {
        val authorization = entity(flowType = "OAUTH2_AUTHORIZE", sessionDate = NOW.minusMinutes(3))
        val enrollment = entity(
            steps = arrayOf("CONFIRM", "MFA_ENROLLMENT"),
            flowType = "MFA_ENROLLMENT",
            sessionDate = NOW.minusMinutes(2)
        )
        givenSessions(authorization, enrollment)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf(), PageParams(0, 20))

        assertEquals(
            listOf(InteractiveFlowType.OAUTH2_AUTHORIZE, InteractiveFlowType.MFA_ENROLLMENT),
            page.items.map { it.flowType }
        )
    }

    @Test
    fun `listSessions - Keeps only the sessions running the type of flow named`() = runTest {
        val matching = entity(steps = arrayOf("CONFIRM", "LINK_PROVIDER"), flowType = "LINK_PROVIDER")
        givenSessions(matching, entity(flowType = "OAUTH2_AUTHORIZE"))
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } returns null

        val page = manager.listSessions(criteriaOf("flow_type" to "link_provider"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    /** The step named is neither the first of the matching session nor the one it stands at. */
    @Test
    fun `listSessions - Keeps the sessions any of whose steps is the step named`() = runTest {
        val matching = entity(steps = arrayOf("SIGN_IN", "MFA_CHALLENGE", "CLAIMS"), sessionDate = NOW.minusMinutes(3))
        val other = entity(steps = arrayOf("SIGN_IN", "CLAIMS"), sessionDate = NOW.minusMinutes(2))
        givenSessions(matching, other)
        givenNoObservation()
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.SIGN_IN, firstArg()) }

        val page = manager.listSessions(criteriaOf("step" to "mfa_challenge"), PageParams(0, 20))

        assertEquals(listOf(matching.id), page.items.map { it.id })
    }

    @Test
    fun `findSessionOrNull - Carries the type of flow and what its handler has to say`() = runTest {
        val session = entity(steps = arrayOf("CONFIRM", "MFA_ENROLLMENT"), flowType = "MFA_ENROLLMENT")
        givenDetailReads(session)
        coEvery { engine.currentStepOrNull(any()) } answers { currentAt(InteractiveFlowStep.CONFIRM, firstArg()) }

        val detail = manager.findSessionOrNull(session.id!!)

        assertEquals(InteractiveFlowType.MFA_ENROLLMENT, detail?.flowType)
        assertEquals(listOf(DebugInformation.Text("said_by_type", "MFA_ENROLLMENT")), detail?.debugInformation)
    }

    /**
     * What [session] stands at, as the engine answers it having walked no follow-up in; the page it presents is not
     * read here.
     */
    private fun currentAt(step: InteractiveFlowStep, session: OnGoingInteractiveFlowSession) =
        InteractiveFlowCurrentStep(step, SIGN_IN_ANY_ACCOUNT, session)


    private suspend fun criteriaOf(
        vararg filters: Pair<String, String>,
        sort: String? = null,
        query: String? = null
    ): CollectionCriteria {
        coEvery { sessionRepository.findDistinctInitiatingClientIds() } returns listOf("web-app", "legacy")
        coEvery { clientManager.getClientFieldValues(listOf("web-app", "legacy")) } returns
            listOf("web-app", "mobile-app", "legacy").map { CollectionFieldValue(it, "fields.client_id.$it") }
        givenClientsReferenced()
        return manager.capabilities().criteriaOf(*filters, sort = sort, query = query)
    }

    private suspend fun placeCriteria(): CollectionCriteria =
        manager.securityContextCapabilities().criteriaOf()

    /**
     * Answer the references to clients from the display names the configuration gives: `mobile-app` is declared
     * without one.
     */
    private fun givenClientsReferenced() {
        val displayNames = mapOf("web-app" to "Web app")
        coEvery { clientManager.getClientReferences(any()) } answers {
            firstArg<Collection<String>>().associateWith { ClientReference(it, displayNames[it]) }
        }
    }

    private fun givenSessions(vararg entities: InteractiveFlowSessionEntity) {
        coEvery { sessionRepository.findAll() } returns flowOf(*entities)
        givenUsersRead()
    }

    private fun givenNoObservation() {
        coEvery { securityContextRepository.findAll() } returns flowOf()
    }

    private fun givenObservations(vararg entities: InteractiveFlowSessionSecurityContextEntity) {
        coEvery { securityContextRepository.findAll() } returns flowOf(*entities)
    }

    /**
     * Answer the read of the users a page names from [knownUsers], which [givenUser] fills.
     */
    private fun givenUsersRead() {
        coEvery { collectedClaimManager.listUsersWithIdentifierClaims(any()) } answers {
            firstArg<List<UUID>>().mapNotNull { id -> knownUsers[id]?.let { id to it } }.toMap()
        }
    }

    private fun givenUser(userId: UUID, email: String) {
        val user = User(id = userId, status = UserStatus.ENABLED, creationDate = NOW, sessionId = null)
        val identifierClaim = CollectedClaim(
            userId = userId,
            claim = mockk<EnabledClaim>(),
            value = email,
            verified = true,
            collectionDate = NOW,
            verificationDate = NOW
        )
        knownUsers[userId] = UserWithIdentifierClaims(user, listOf(identifierClaim))
    }

    private fun givenDetailReads(session: InteractiveFlowSessionEntity) {
        coEvery { sessionRepository.findById(session.id!!) } returns session
        session.userId?.let { userId ->
            coEvery { collectedClaimManager.findUserWithIdentifierClaimsOrNull(userId) } answers { knownUsers[userId] }
        }
        val typeHandler = mockk<InteractiveFlowTypeHandler>()
        coEvery { typeHandler.debugInformation(capture(handedToTypeHandler)) } returns
            listOf(DebugInformation.Text("said_by_type", session.flowType))
        every { handlerRegistry.getForFlowType(InteractiveFlowType.valueOf(session.flowType)) } returns typeHandler
        session.steps.forEach { step ->
            val handler = mockk<InteractiveFlowStepHandler>()
            coEvery { handler.debugInformation(capture(handedToHandlers)) } returns
                listOf(DebugInformation.Text("said_by_${step.lowercase()}", "yes"))
            every { handlerRegistry.getForStep(InteractiveFlowStep.valueOf(step)) } returns handler
        }
    }

    private fun observation(
        sessionId: UUID,
        ip: String = "127.0.0.1",
        userAgent: String? = null,
        firstSeenDate: LocalDateTime = NOW.minusMinutes(1),
        lastSeenDate: LocalDateTime = NOW,
        provenDate: LocalDateTime? = null
    ) = InteractiveFlowSessionSecurityContextEntity(
        sessionId = sessionId,
        fingerprint = "fingerprint-$ip-$userAgent",
        ip = ip,
        userAgent = userAgent,
        firstSeenDate = firstSeenDate,
        lastSeenDate = lastSeenDate,
        provenDate = provenDate
    )

    private fun entity(
        id: UUID = UUID.randomUUID(),
        steps: Array<String> = arrayOf("SIGN_IN"),
        completedSteps: Array<String> = emptyArray(),
        flowType: String = "OAUTH2_AUTHORIZE",
        initiatingClientId: String? = null,
        sessionDate: LocalDateTime = NOW.minusMinutes(2),
        expirationDate: LocalDateTime = NOW.plusMinutes(10),
        userId: UUID? = null,
        signedUp: Boolean = false,
        redirectType: String? = null,
        completeDate: LocalDateTime? = null,
        cancelDate: LocalDateTime? = null,
        errorDate: LocalDateTime? = null,
        errorDetailsId: String? = null,
    ) = InteractiveFlowSessionEntity(
        steps = steps,
        completedSteps = completedSteps,
        flowType = flowType,
        initiatingClientId = initiatingClientId,
        sessionDate = sessionDate,
        flowId = "flow",
        expirationDate = expirationDate,
        userId = userId,
        signedUp = signedUp,
        redirectUri = (redirectType ?: completeDate)?.let { "https://client.example.com/callback" },
        redirectType = redirectType ?: completeDate?.let { "AUTHORIZATION_CODE" },
        completeDate = completeDate,
        cancelDate = cancelDate,
        errorDate = errorDate,
        errorDetailsId = errorDetailsId,
    ).apply { this.id = id }
}
