package com.sympauthy.business.sharedsignals

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.platform.enumValueOfWireNameOrNull
import com.sympauthy.platform.wireName
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.io.IOException
import java.time.Instant

@Singleton
class QueuedSecurityEventMapper(
    @Inject private val objectMapper: ObjectMapper
) {

    /**
     * The payload a queue item carrying [event] is written with. Its type is the item's kind, not the payload's.
     */
    fun toPayload(event: QueuedSecurityEvent): String {
        val caep = event as? QueuedCaepEvent
        return objectMapper.writeValueAsString(
            Payload(
                clientId = event.clientId,
                id = event.id,
                issueDate = event.issueDate.epochSecond,
                transactionId = caep?.transactionId,
                subject = caep?.subject,
                eventDate = caep?.eventDate?.epochSecond,
                initiatingEntity = caep?.initiatingEntity?.wireName,
                sessionId = (event as? QueuedSessionRevoked)?.sessionId,
                credentialType = (event as? QueuedCredentialChange)?.credentialType?.wireName,
                changeType = (event as? QueuedCredentialChange)?.changeType?.wireName,
                state = (event as? QueuedVerification)?.state
            )
        )
    }

    /**
     * The event of [type] that [payload] carries.
     *
     * Throws `mapper.queued_security_event.invalid_property`, internal, where it does not read as one, naming the
     * first property missing or unreadable.
     */
    fun toQueuedSecurityEvent(type: SecurityEventType, payload: String): QueuedSecurityEvent {
        val read = try {
            objectMapper.readValue(payload, Payload::class.java)
        } catch (failure: IOException) {
            throw invalidProperty("payload", failure)
        } ?: throw invalidProperty("payload")
        val issueDate = Instant.ofEpochSecond(read.issueDate)
        return when (type) {
            SecurityEventType.SESSION_REVOKED -> QueuedSessionRevoked(
                clientId = read.clientId,
                id = read.id,
                issueDate = issueDate,
                transactionId = read.transactionId ?: throw invalidProperty("transactionId"),
                subject = read.subject ?: throw invalidProperty("subject"),
                eventDate = read.eventDate?.let(Instant::ofEpochSecond) ?: throw invalidProperty("eventDate"),
                initiatingEntity = readInitiatingEntity(read),
                sessionId = read.sessionId ?: throw invalidProperty("sessionId")
            )
            SecurityEventType.CREDENTIAL_CHANGE -> QueuedCredentialChange(
                clientId = read.clientId,
                id = read.id,
                issueDate = issueDate,
                transactionId = read.transactionId ?: throw invalidProperty("transactionId"),
                subject = read.subject ?: throw invalidProperty("subject"),
                eventDate = read.eventDate?.let(Instant::ofEpochSecond) ?: throw invalidProperty("eventDate"),
                initiatingEntity = readInitiatingEntity(read),
                credentialType = enumValueOfWireNameOrNull<CredentialType>(read.credentialType)
                    ?: throw invalidProperty("credentialType"),
                changeType = enumValueOfWireNameOrNull<CredentialChangeType>(read.changeType)
                    ?: throw invalidProperty("changeType")
            )
            SecurityEventType.VERIFICATION -> QueuedVerification(
                clientId = read.clientId,
                id = read.id,
                issueDate = issueDate,
                state = read.state
            )
        }
    }

    private fun readInitiatingEntity(read: Payload): InitiatingEntity =
        enumValueOfWireNameOrNull<InitiatingEntity>(read.initiatingEntity) ?: throw invalidProperty("initiatingEntity")

    private fun invalidProperty(invalidProperty: String, cause: Throwable? = null): BusinessException =
        internalBusinessExceptionOf(
            detailsId = "mapper.queued_security_event.invalid_property",
            throwable = cause,
            values = arrayOf("property" to invalidProperty)
        )

    /**
     * The JSON document a queued Security Event Token's payload is. Its dates are in seconds since the epoch, as the
     * token carries them.
     */
    @Serdeable
    internal data class Payload(
        val clientId: String,
        val id: String,
        val issueDate: Long,
        val transactionId: String? = null,
        val subject: String? = null,
        val eventDate: Long? = null,
        val initiatingEntity: String? = null,
        val sessionId: String? = null,
        val credentialType: String? = null,
        val changeType: String? = null,
        val state: String? = null
    )
}
