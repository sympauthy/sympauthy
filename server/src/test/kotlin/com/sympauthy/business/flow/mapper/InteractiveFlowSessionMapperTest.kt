package com.sympauthy.business.flow.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.data.model.flow.InteractiveFlowSessionEntity
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.URI
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionMapperTest {

    private val mapper = InteractiveFlowSessionMapper()

    @Test
    fun `toInteractiveFlowSession - maps to Failed when errorDate is not null`() {
        val id = UUID.randomUUID()
        val entity = entity(
            id = id,
            errorDate = LocalDateTime.now().minusMinutes(1),
            errorDetailsId = "some.error",
            errorDescriptionId = "some.description",
            errorValues = mapOf("key" to "value"),
        )

        val session = mapper.toInteractiveFlowSession(entity)

        assertTrue(session is FailedInteractiveFlowSession)
        session as FailedInteractiveFlowSession
        assertEquals(id, session.id)
        assertEquals("some.error", session.errorDetailsId)
        assertEquals("some.description", session.errorDescriptionId)
        assertEquals(mapOf("key" to "value"), session.errorValues)
    }

    @Test
    fun `toInteractiveFlowSession - maps to synthesized expired Failed when session has expired`() {
        val id = UUID.randomUUID()
        val expirationDate = LocalDateTime.now().minusMinutes(1)
        val entity = entity(
            id = id,
            expirationDate = expirationDate,
            // No error and no completion: the expiration must take precedence.
            errorDate = null,
            completeDate = null,
        )

        val session = mapper.toInteractiveFlowSession(entity)

        assertTrue(session is FailedInteractiveFlowSession)
        session as FailedInteractiveFlowSession
        assertEquals(id, session.id)
        assertEquals("auth.interactive_flow_session.validate.expired", session.errorDetailsId)
        assertEquals("description.oauth2.expired", session.errorDescriptionId)
        assertEquals(mapOf("expirationDate" to expirationDate.toString()), session.errorValues)
        assertEquals(expirationDate, session.errorDate)
    }

    @Test
    fun `toInteractiveFlowSession - maps to Completed when completeDate is not null`() {
        val id = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val completeDate = LocalDateTime.now()
        val entity = entity(
            id = id,
            userId = userId,
            completeDate = completeDate,
            redirectUri = "https://client.example.com/callback",
            redirectType = InteractiveFlowRedirectType.AUTHORIZATION_CODE.name,
        )

        val session = mapper.toInteractiveFlowSession(entity)

        assertTrue(session is CompletedInteractiveFlowSession)
        session as CompletedInteractiveFlowSession
        assertEquals(id, session.id)
        assertEquals(userId, session.userId)
        assertEquals(completeDate, session.completeDate)
        assertEquals(
            InteractiveFlowHandBack(
                uri = URI.create("https://client.example.com/callback"),
                type = InteractiveFlowRedirectType.AUTHORIZATION_CODE
            ),
            session.handBack
        )
    }

    @Test
    fun `toInteractiveFlowSession - maps to Cancelled when cancelDate is not null`() {
        val id = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val cancelDate = LocalDateTime.now()
        val entity = entity(
            id = id,
            userId = userId,
            redirectUri = "https://client.example.com/account",
            redirectType = InteractiveFlowRedirectType.PLAIN.name,
            returnState = "xyz",
            cancelDate = cancelDate,
        )

        val session = mapper.toInteractiveFlowSession(entity)

        assertTrue(session is CancelledInteractiveFlowSession)
        session as CancelledInteractiveFlowSession
        assertEquals(id, session.id)
        assertEquals(userId, session.userId)
        assertEquals(cancelDate, session.cancelDate)
        assertEquals(
            InteractiveFlowHandBack(
                uri = URI.create("https://client.example.com/account"),
                type = InteractiveFlowRedirectType.PLAIN,
                returnState = "xyz"
            ),
            session.handBack
        )
    }

    @Test
    fun `toInteractiveFlowSession - maps to OnGoing otherwise`() {
        val id = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val mfaPassedDate = LocalDateTime.now().minusMinutes(1)
        val entity = entity(
            id = id,
            userId = userId,
            mfaPassedDate = mfaPassedDate,
            version = 7,
            flowType = InteractiveFlowType.LINK_PROVIDER.name,
        )

        val session = mapper.toInteractiveFlowSession(entity)

        assertTrue(session is OnGoingInteractiveFlowSession)
        session as OnGoingInteractiveFlowSession
        assertEquals(id, session.id)
        assertEquals(listOf(InteractiveFlowStep.SIGN_IN), session.steps)
        assertEquals(InteractiveFlowType.LINK_PROVIDER, session.flowType)
        assertEquals(userId, session.userId)
        assertEquals(mfaPassedDate, session.mfaPassedDate)
        assertEquals(7L, session.version)
    }

    @Test
    fun `toInteractiveFlowSession - Maps the step the end-user went back to`() {
        val entity = entity(reopenedStep = InteractiveFlowStep.CLAIMS.name)

        val session = mapper.toInteractiveFlowSession(entity) as OnGoingInteractiveFlowSession

        assertEquals(InteractiveFlowStep.CLAIMS, session.reopenedStep)
    }

    @Test
    fun `toInteractiveFlowSession - throws when the step gone back to is unknown`() {
        val entity = entity(reopenedStep = "UNKNOWN")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
    }

    @Test
    fun `toInteractiveFlowSession - throws when OnGoing entity has no id`() {
        val entity = entity(id = null)

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when Completed entity has no userId`() {
        val entity = entity(
            id = UUID.randomUUID(),
            userId = null,
            completeDate = LocalDateTime.now(),
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when a Completed or Cancelled entity hands back nowhere`() {
        val completed = entity(userId = UUID.randomUUID(), completeDate = LocalDateTime.now())
        val cancelled = entity(cancelDate = LocalDateTime.now())

        listOf(completed, cancelled).forEach { entity ->
            val exception = assertThrows<BusinessException> {
                mapper.toInteractiveFlowSession(entity)
            }
            assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
            assertEquals(mapOf("property" to "redirectUri"), exception.values)
        }
    }

    @Test
    fun `toInteractiveFlowSession - Records on an expired session what it had become`() {
        val expired = LocalDateTime.now().minusMinutes(1)
        val completed = entity(
            userId = UUID.randomUUID(),
            completeDate = LocalDateTime.now().minusMinutes(30),
            expirationDate = expired
        )
        val running = entity(expirationDate = expired)
        val failed = entity(
            errorDate = LocalDateTime.now().minusMinutes(30),
            errorDetailsId = "some.error",
            expirationDate = expired
        )

        assertEquals(
            InteractiveFlowSessionStatus.COMPLETED,
            (mapper.toInteractiveFlowSession(completed) as FailedInteractiveFlowSession).statusAtExpiry
        )
        assertEquals(
            InteractiveFlowSessionStatus.EXPIRED,
            (mapper.toInteractiveFlowSession(running) as FailedInteractiveFlowSession).statusAtExpiry
        )
        assertNull((mapper.toInteractiveFlowSession(failed) as FailedInteractiveFlowSession).statusAtExpiry)
    }

    @Test
    fun `toInteractiveFlowSession - throws when Failed entity has no errorDetailsId`() {
        val entity = entity(
            id = UUID.randomUUID(),
            errorDate = LocalDateTime.now().minusMinutes(1),
            errorDetailsId = null,
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when a step is unknown`() {
        val entity = entity(rawSteps = arrayOf("UNKNOWN"))

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when a completed step is unknown`() {
        val entity = entity(completedSteps = arrayOf("UNKNOWN"))

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when redirectType is unknown`() {
        val entity = entity(redirectUri = "https://client.test/callback", redirectType = "UNKNOWN")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when a redirect uri is malformed`() {
        val entity = entity(redirectUri = "https://client.test/a b", redirectType = "PLAIN")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSession - throws when a redirect uri has no type`() {
        val entity = entity(redirectUri = "https://client.test/callback")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals("redirectType", exception.values["property"])
    }

    @Test
    fun `toInteractiveFlowSession - Hands back nowhere a session holding no redirect`() {
        val entity = entity(errorDate = LocalDateTime.now(), errorDetailsId = "client.redirect_uri.not_allowed")

        assertNull(mapper.toInteractiveFlowSession(entity).handBack)
    }

    @Test
    fun `toInteractiveFlowSession - carries the initiating client id`() {
        val session = mapper.toInteractiveFlowSession(entity(initiatingClientId = "web-app"))

        assertEquals("web-app", session.initiatingClientId)
    }

    @Test
    fun `toInteractiveFlowSession - carries the ui_locales in their order, a failed session included`() {
        val uiLocales = arrayOf("fr-CA", "fr", "en")

        val onGoing = mapper.toInteractiveFlowSession(entity(uiLocales = uiLocales))
        val failed = mapper.toInteractiveFlowSession(
            entity(uiLocales = uiLocales, errorDate = LocalDateTime.now(), errorDetailsId = "authorize.scope.invalid")
        )

        assertEquals(listOf("fr-CA", "fr", "en"), onGoing.uiLocales)
        assertEquals(listOf("fr-CA", "fr", "en"), failed.uiLocales)
    }

    @Test
    fun `toStatus - Reads failed from the error date`() {
        val entity = entity(errorDate = LocalDateTime.now().minusMinutes(1), errorDetailsId = "some.error")

        assertEquals(InteractiveFlowSessionStatus.FAILED, mapper.toStatus(entity))
    }

    @Test
    fun `toStatus - Reads cancelled from the cancel date`() {
        val entity = entity(cancelDate = LocalDateTime.now().minusMinutes(1))

        assertEquals(InteractiveFlowSessionStatus.CANCELLED, mapper.toStatus(entity))
    }

    @Test
    fun `toStatus - Reads completed from the complete date`() {
        val entity = entity(completeDate = LocalDateTime.now().minusMinutes(1))

        assertEquals(InteractiveFlowSessionStatus.COMPLETED, mapper.toStatus(entity))
    }

    @Test
    fun `toStatus - Reads expired only when no terminal column is set`() {
        val entity = entity(expirationDate = LocalDateTime.now().minusMinutes(1))

        assertEquals(InteractiveFlowSessionStatus.EXPIRED, mapper.toStatus(entity))
    }

    @Test
    fun `toStatus - Stays completed for a session that has since expired`() {
        val entity = entity(
            completeDate = LocalDateTime.now().minusMinutes(30),
            expirationDate = LocalDateTime.now().minusMinutes(1)
        )

        assertEquals(InteractiveFlowSessionStatus.COMPLETED, mapper.toStatus(entity))
        assertTrue(mapper.toInteractiveFlowSession(entity) is FailedInteractiveFlowSession)
    }

    @Test
    fun `toStatus - Stays cancelled for a session that has since expired`() {
        val entity = entity(
            cancelDate = LocalDateTime.now().minusMinutes(30),
            expirationDate = LocalDateTime.now().minusMinutes(1)
        )

        assertEquals(InteractiveFlowSessionStatus.CANCELLED, mapper.toStatus(entity))
    }

    @Test
    fun `toStatus - Reads ongoing when nothing terminal happened and the session is live`() {
        assertEquals(InteractiveFlowSessionStatus.ONGOING, mapper.toStatus(entity()))
    }

    @Test
    fun `toInteractiveFlowSessionAs - Builds an expired session as OnGoing`() {
        val userId = UUID.randomUUID()
        val entity = entity(
            userId = userId,
            expirationDate = LocalDateTime.now().minusMinutes(1),
            completedSteps = arrayOf(InteractiveFlowStep.CONFIRM.name)
        )

        val session = mapper.toInteractiveFlowSessionAs(entity, InteractiveFlowSessionStatus.EXPIRED)

        assertTrue(session is OnGoingInteractiveFlowSession)
        session as OnGoingInteractiveFlowSession
        assertEquals(userId, session.userId)
        assertEquals(listOf(InteractiveFlowStep.CONFIRM), session.completedSteps)
    }

    @Test
    fun `toInteractiveFlowSessionAs - Builds a completed session that has since expired as Completed`() {
        val entity = entity(
            userId = UUID.randomUUID(),
            completeDate = LocalDateTime.now().minusMinutes(30),
            expirationDate = LocalDateTime.now().minusMinutes(1),
            redirectUri = "https://client.example.com/callback",
            redirectType = InteractiveFlowRedirectType.AUTHORIZATION_CODE.name,
        )

        val session = mapper.toInteractiveFlowSessionAs(entity, InteractiveFlowSessionStatus.COMPLETED)

        assertTrue(session is CompletedInteractiveFlowSession)
    }

    @Test
    fun `toInteractiveFlowSession - Carries the flow type and the steps whatever the status of the session`() {
        val steps = arrayOf(InteractiveFlowStep.CONFIRM.name, InteractiveFlowStep.MFA_ENROLLMENT.name)
        val flowType = InteractiveFlowType.MFA_ENROLLMENT.name
        val sessions = listOf(
            entity(rawSteps = steps, flowType = flowType),
            entity(
                rawSteps = steps,
                flowType = flowType,
                userId = UUID.randomUUID(),
                completeDate = LocalDateTime.now(),
                redirectUri = "https://client.example.com/account",
                redirectType = InteractiveFlowRedirectType.PLAIN.name
            ),
            entity(
                rawSteps = steps,
                flowType = flowType,
                cancelDate = LocalDateTime.now(),
                redirectUri = "https://client.example.com/account",
                redirectType = InteractiveFlowRedirectType.PLAIN.name
            ),
            entity(rawSteps = steps, flowType = flowType, errorDate = LocalDateTime.now(), errorDetailsId = "e"),
            entity(rawSteps = steps, flowType = flowType, expirationDate = LocalDateTime.now().minusMinutes(1))
        ).map(mapper::toInteractiveFlowSession)

        sessions.forEach { session ->
            assertEquals(InteractiveFlowType.MFA_ENROLLMENT, session.flowType, session::class.simpleName)
            assertEquals(
                listOf(InteractiveFlowStep.CONFIRM, InteractiveFlowStep.MFA_ENROLLMENT),
                session.steps,
                session::class.simpleName
            )
        }
    }

    @Test
    fun `toInteractiveFlowSession - throws when the flow type is unknown`() {
        val entity = entity(flowType = "NOT_A_FLOW_TYPE")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSession(entity)
        }
        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals("flowType", exception.values["property"])
    }

    @Test
    fun `toFlowType - Reads the column whatever the status of the session`() {
        val entity = entity(
            flowType = InteractiveFlowType.LINK_PROVIDER.name,
            errorDate = LocalDateTime.now().minusMinutes(1),
            errorDetailsId = "some.error"
        )

        assertEquals(InteractiveFlowType.LINK_PROVIDER, mapper.toFlowType(entity))
    }

    @Test
    fun `toSteps - Reads the column whatever the status of the session`() {
        val entity = entity(
            rawSteps = arrayOf(InteractiveFlowStep.SIGN_UP.name, InteractiveFlowStep.CLAIMS.name),
            cancelDate = LocalDateTime.now().minusMinutes(1)
        )

        assertEquals(listOf(InteractiveFlowStep.SIGN_UP, InteractiveFlowStep.CLAIMS), mapper.toSteps(entity))
    }

    @Test
    fun `toSteps - Throws when a step is unknown`() {
        val entity = entity(rawSteps = arrayOf("NOT_A_STEP"))

        val exception = assertThrows<BusinessException> { mapper.toSteps(entity) }

        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
        assertEquals("steps", exception.values["property"])
    }

    @Test
    fun `toCompletedSteps - Reads the column whatever the status of the session`() {
        val entity = entity(
            completedSteps = arrayOf(InteractiveFlowStep.CONFIRM.name),
            errorDate = LocalDateTime.now().minusMinutes(1),
            errorDetailsId = "some.error"
        )

        assertEquals(listOf(InteractiveFlowStep.CONFIRM), mapper.toCompletedSteps(entity))
    }

    @Test
    fun `toCompletedSteps - Throws when a completed step is unknown`() {
        val entity = entity(completedSteps = arrayOf("NOT_A_STEP"))

        val exception = assertThrows<BusinessException> { mapper.toCompletedSteps(entity) }

        assertEquals("mapper.interactive_flow_session.invalid_property", exception.detailsId)
    }

    private fun entity(
        id: UUID? = UUID.randomUUID(),
        rawSteps: Array<String>? = null,
        completedSteps: Array<String> = emptyArray(),
        reopenedStep: String? = null,
        step: InteractiveFlowStep = InteractiveFlowStep.SIGN_IN,
        flowType: String = InteractiveFlowType.OAUTH2_AUTHORIZE.name,
        flowId: String? = "flow",
        initiatingClientId: String? = null,
        sessionDate: LocalDateTime = LocalDateTime.now().minusMinutes(2),
        expirationDate: LocalDateTime = LocalDateTime.now().plusMinutes(10),
        version: Long = 0,
        userId: UUID? = null,
        mfaPassedDate: LocalDateTime? = null,
        redirectUri: String? = null,
        redirectType: String? = null,
        returnState: String? = null,
        uiLocales: Array<String> = emptyArray(),
        completeDate: LocalDateTime? = null,
        cancelDate: LocalDateTime? = null,
        errorDate: LocalDateTime? = null,
        errorDetailsId: String? = null,
        errorDescriptionId: String? = null,
        errorValues: Map<String, String>? = null,
    ): InteractiveFlowSessionEntity {
        return InteractiveFlowSessionEntity(
            version = version,
            steps = rawSteps ?: arrayOf(step.name),
            flowType = flowType,
            initiatingClientId = initiatingClientId,
            completedSteps = completedSteps,
            reopenedStep = reopenedStep,
            sessionDate = sessionDate,
            flowId = flowId,
            expirationDate = expirationDate,
            userId = userId,
            mfaPassedDate = mfaPassedDate,
            redirectUri = redirectUri,
            redirectType = redirectType,
            returnState = returnState,
            uiLocales = uiLocales,
            completeDate = completeDate,
            cancelDate = cancelDate,
            errorDate = errorDate,
            errorDetailsId = errorDetailsId,
            errorDescriptionId = errorDescriptionId,
            errorValues = errorValues,
        ).apply { this.id = id }
    }
}
