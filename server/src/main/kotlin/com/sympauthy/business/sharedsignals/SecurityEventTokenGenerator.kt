package com.sympauthy.business.sharedsignals

import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Signs the Security Event Tokens of a client's stream, with the key id tokens are signed with, as OpenID Shared
 * Signals Framework 1.0 §4.1 shapes them: `iss`, `aud`, `iat`, `jti`, `sub_id`, one event, and `txn` on a CAEP event,
 * with no `sub` and no `exp`.
 */
@Singleton
class SecurityEventTokenGenerator(
    @Inject private val jwtManager: JwtManager,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * Sign [event] with the key current now, carrying the claims it was written with.
     *
     * It is signed again at every attempt to deliver it, so that an event retried after
     * `advanced.jwt.public-alg` changed is signed with a key `jwks_uri` still publishes; its claims, `jti` and `iat`
     * included, are the same at every attempt.
     */
    suspend fun generateSecurityEventToken(event: QueuedSecurityEvent): String {
        val issuer = uncheckedAuthConfig.orThrow().issuer
        return jwtManager.create(JwtManager.PUBLIC_KEY, headers = mapOf("typ" to TYPE)) {
            jwtID(event.id)
            audience(event.clientId)
            issueTime(Date.from(event.issueDate))
            if (event is QueuedCaepEvent) claim(TRANSACTION, event.transactionId)
            claim(SUBJECT_ID, subjectOf(event, issuer))
            claim(EVENTS, mapOf(event.type.uri to eventOf(event)))
        }
    }

    /**
     * The subject [event] is about: the person by the `sub` the client knows them by, the session beside them on a
     * `session-revoked`, and the stream itself on a verification event, as §8.1.4.1 requires.
     */
    private fun subjectOf(event: QueuedSecurityEvent, issuer: String): Map<String, Any> = when (event) {
        is QueuedSessionRevoked -> mapOf(
            FORMAT to COMPLEX,
            USER to issuerSubject(issuer, event.subject),
            SESSION to opaque(event.sessionId)
        )
        is QueuedCredentialChange -> issuerSubject(issuer, event.subject)
        is QueuedVerification -> opaque(event.clientId)
    }

    private fun eventOf(event: QueuedSecurityEvent): Map<String, Any> = when (event) {
        is QueuedSessionRevoked -> caepClaimsOf(event)
        is QueuedCredentialChange -> caepClaimsOf(event) + mapOf(
            CREDENTIAL_TYPE to event.credentialType.wireName,
            CHANGE_TYPE to event.changeType.wireName
        )
        is QueuedVerification -> listOfNotNull(event.state?.let { STATE to it }).toMap()
    }

    private fun caepClaimsOf(event: QueuedCaepEvent): Map<String, Any> = mapOf(
        EVENT_TIMESTAMP to event.eventDate.epochSecond,
        INITIATING_ENTITY to event.initiatingEntity.wireName
    )

    private fun issuerSubject(issuer: String, subject: String): Map<String, Any> =
        mapOf(FORMAT to ISS_SUB, ISSUER to issuer, SUB to subject)

    private fun opaque(id: String): Map<String, Any> = mapOf(FORMAT to OPAQUE, ID to id)

    companion object {
        /**
         * The `typ` header RFC 8417 §2.3 recommends, which keeps a Security Event Token from being taken for another
         * kind of JWT.
         */
        const val TYPE = "secevent+jwt"

        const val EVENTS = "events"
        const val SUBJECT_ID = "sub_id"
        const val TRANSACTION = "txn"

        private const val FORMAT = "format"
        private const val COMPLEX = "complex"
        private const val ISS_SUB = "iss_sub"
        private const val OPAQUE = "opaque"
        private const val ISSUER = "iss"
        private const val SUB = "sub"
        private const val ID = "id"
        private const val USER = "user"
        private const val SESSION = "session"
        private const val EVENT_TIMESTAMP = "event_timestamp"
        private const val INITIATING_ENTITY = "initiating_entity"
        private const val CREDENTIAL_TYPE = "credential_type"
        private const val CHANGE_TYPE = "change_type"
        private const val STATE = "state"
    }
}
