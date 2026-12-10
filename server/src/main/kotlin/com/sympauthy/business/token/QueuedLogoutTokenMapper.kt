package com.sympauthy.business.token

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.annotation.Serdeable
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.io.IOException

@Singleton
class QueuedLogoutTokenMapper(
    @Inject private val objectMapper: ObjectMapper
) {

    /**
     * The payload a queue item carrying [token] is written with.
     */
    fun toPayload(token: QueuedLogoutToken): String = objectMapper.writeValueAsString(
        Payload(
            clientId = token.clientId,
            subject = token.subject,
            sessionId = token.sessionId
        )
    )

    /**
     * The logout token [payload] carries.
     *
     * Throws `mapper.queued_logout_token.invalid_property`, internal, where it does not read as one.
     */
    fun toQueuedLogoutToken(payload: String): QueuedLogoutToken {
        val read = try {
            objectMapper.readValue(payload, Payload::class.java)
        } catch (failure: IOException) {
            throw invalidProperty("payload", failure)
        } ?: throw invalidProperty("payload")
        return QueuedLogoutToken(
            clientId = read.clientId,
            subject = read.subject,
            sessionId = read.sessionId
        )
    }

    private fun invalidProperty(invalidProperty: String, cause: Throwable? = null): BusinessException =
        internalBusinessExceptionOf(
            detailsId = "mapper.queued_logout_token.invalid_property",
            throwable = cause,
            values = arrayOf("property" to invalidProperty)
        )

    /**
     * The JSON document a queued logout token's payload is.
     */
    @Serdeable
    internal data class Payload(
        val clientId: String,
        val subject: String,
        val sessionId: String
    )
}
