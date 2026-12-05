package com.sympauthy.business.flow.step.passwordreset.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.data.model.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetEntity
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionStepPasswordResetMapperTest {

    private val mapper = InteractiveFlowSessionStepPasswordResetMapper()
    private val requestedDate = LocalDateTime.of(2026, 11, 15, 10, 0)

    private fun entity(
        salt: ByteArray = ByteArray(0),
        hashedPassword: ByteArray = ByteArray(0),
        passwordChosenDate: LocalDateTime? = null
    ) = InteractiveFlowSessionStepPasswordResetEntity(
        sessionId = UUID.randomUUID(),
        login = "person@example.com",
        userId = UUID.randomUUID(),
        requestedDate = requestedDate,
        codeProvenDate = requestedDate.plusMinutes(1),
        salt = salt,
        hashedPassword = hashedPassword,
        passwordChosenDate = passwordChosenDate
    )

    @Test
    fun `toInteractiveFlowSessionStepPasswordReset - Reads no new password before one is chosen`() {
        val reset = mapper.toInteractiveFlowSessionStepPasswordReset(entity())

        assertNull(reset.newPassword)
        assertNull(reset.passwordChosenDate)
    }

    @Test
    fun `toInteractiveFlowSessionStepPasswordReset - Reads the new password once one is chosen`() {
        val chosenDate = requestedDate.plusMinutes(2)
        val reset = mapper.toInteractiveFlowSessionStepPasswordReset(
            entity(salt = byteArrayOf(1), hashedPassword = byteArrayOf(2), passwordChosenDate = chosenDate)
        )

        assertArrayEquals(byteArrayOf(1), reset.newPassword?.salt)
        assertArrayEquals(byteArrayOf(2), reset.newPassword?.hash)
        assertEquals(chosenDate, reset.passwordChosenDate)
    }

    @Test
    fun `toInteractiveFlowSessionStepPasswordReset - Refuses a chosen password with no hash`() {
        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionStepPasswordReset(
                entity(salt = byteArrayOf(1), passwordChosenDate = requestedDate.plusMinutes(2))
            )
        }

        assertEquals("mapper.interactive_flow_session_step_password_reset.invalid_property", exception.detailsId)
        assertEquals("hashedPassword", exception.values["property"])
    }

    @Test
    fun `toInteractiveFlowSessionStepPasswordReset - Refuses a hash with no date it was chosen at`() {
        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionStepPasswordReset(
                entity(salt = byteArrayOf(1), hashedPassword = byteArrayOf(2))
            )
        }

        assertEquals("mapper.interactive_flow_session_step_password_reset.invalid_property", exception.detailsId)
        assertEquals("hashedPassword", exception.values["property"])
    }
}
