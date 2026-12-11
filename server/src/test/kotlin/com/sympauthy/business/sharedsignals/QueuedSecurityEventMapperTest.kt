package com.sympauthy.business.sharedsignals

import com.sympauthy.business.exception.BusinessException
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

class QueuedSecurityEventMapperTest {

    private val mapper = QueuedSecurityEventMapper(ObjectMapper.getDefault())

    private val issueDate = Instant.ofEpochSecond(1_765_000_000)

    @Test
    fun `toQueuedSecurityEvent - Reads back every event it wrote`() {
        val events = listOf(
            QueuedSessionRevoked(
                clientId = "my-app", id = "jti-1", issueDate = issueDate, transactionId = "txn",
                subject = "sub", eventDate = issueDate.minusSeconds(5), initiatingEntity = InitiatingEntity.ADMIN,
                sessionId = "sid"
            ),
            QueuedCredentialChange(
                clientId = "my-app", id = "jti-2", issueDate = issueDate, transactionId = "txn",
                subject = "sub", eventDate = issueDate, initiatingEntity = InitiatingEntity.USER,
                credentialType = CredentialType.APP, changeType = CredentialChangeType.DELETE
            ),
            QueuedVerification(clientId = "my-app", id = "jti-3", issueDate = issueDate, state = "state"),
            QueuedVerification(clientId = "my-app", id = "jti-4", issueDate = issueDate, state = null)
        )

        events.forEach { event ->
            assertEquals(event, mapper.toQueuedSecurityEvent(event.type, mapper.toPayload(event)))
        }
    }

    @Test
    fun `toQueuedSecurityEvent - Refuses an event missing what its type carries`() {
        val verification = QueuedVerification(clientId = "my-app", id = "jti", issueDate = issueDate, state = null)

        val exception = assertThrows<BusinessException> {
            mapper.toQueuedSecurityEvent(SecurityEventType.SESSION_REVOKED, mapper.toPayload(verification))
        }

        assertEquals("mapper.queued_security_event.invalid_property", exception.detailsId)
    }
}
