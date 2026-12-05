package com.sympauthy.business.flow.step.confirm.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.data.model.flow.step.confirm.InteractiveFlowSessionStepConfirmEntity
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionStepConfirmMapperTest {

    private val mapper = InteractiveFlowSessionStepConfirmMapper()

    @Test
    fun `toInteractiveFlowSessionStepConfirm - maps all fields`() {
        val sessionId = UUID.randomUUID()
        val confirmedDate = LocalDateTime.now().minusMinutes(1)
        val entity = InteractiveFlowSessionStepConfirmEntity(
            sessionId = sessionId,
            action = ConfirmActionType.LINK_PROVIDER.name,
            clientId = "client",
            confirmedDate = confirmedDate,
        )

        val confirm = mapper.toInteractiveFlowSessionStepConfirm(entity)

        assertEquals(sessionId, confirm.sessionId)
        assertEquals(ConfirmActionType.LINK_PROVIDER, confirm.action)
        assertEquals("client", confirm.clientId)
        assertEquals(confirmedDate, confirm.confirmedDate)
    }

    @Test
    fun `toInteractiveFlowSessionStepConfirm - maps an admin-initiated confirmation with no client`() {
        val entity = InteractiveFlowSessionStepConfirmEntity(
            sessionId = UUID.randomUUID(),
            action = ConfirmActionType.ENROLL_MFA.name,
        )

        val confirm = mapper.toInteractiveFlowSessionStepConfirm(entity)

        assertNull(confirm.clientId)
        assertNull(confirm.confirmedDate)
    }

    @Test
    fun `toInteractiveFlowSessionStepConfirm - throws when action is unknown`() {
        val entity = InteractiveFlowSessionStepConfirmEntity(
            sessionId = UUID.randomUUID(),
            action = "UNKNOWN",
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionStepConfirm(entity)
        }
        assertEquals("mapper.interactive_flow_session_step_confirm.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }
}
