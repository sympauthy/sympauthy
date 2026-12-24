package com.sympauthy.data.flow.type.oauth2authorize

import io.micronaut.data.annotation.Id
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

interface InteractiveFlowSessionTypeOAuth2AuthorizeRepository :
    CoroutineCrudRepository<InteractiveFlowSessionTypeOAuth2AuthorizeEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionTypeOAuth2AuthorizeEntity?

    /**
     * Write the moment a credential of the session's account was proven, the moment this server saw it proven, and
     * the password or the passkey it was where it was one, and answer how many rows that moved — zero where the
     * session has no OAuth2 record.
     *
     * It answers a count where [updateGrantedScopes] answers nothing, because nothing reads the record
     * back after it: a lost write there surfaces on the next `fetchOAuth2`, and a lost write here would
     * ship an authorization whose tokens silently state no `auth_time` at all.
     */
    suspend fun updateAuthenticationDate(
        @Id sessionId: UUID,
        authenticationDate: LocalDateTime,
        credentialProvenDate: LocalDateTime,
        passwordId: UUID?,
        passkeyId: UUID?
    ): Int

    /**
     * Write the password a credential proven earlier in the session turned out to be, and answer how many
     * rows that moved, for the reason [updateAuthenticationDate] answers one.
     */
    suspend fun updatePasswordId(
        @Id sessionId: UUID,
        passwordId: UUID
    ): Int

    /**
     * Write the moment the session's consentable scopes were consented and how, and answer how many rows that moved,
     * for the reason [updateAuthenticationDate] answers one.
     */
    suspend fun updateConsentedAt(
        @Id sessionId: UUID,
        consentedAt: LocalDateTime,
        consentedBy: String
    ): Int

    suspend fun updateGrantedScopes(
        @Id sessionId: UUID,
        grantedScopes: List<String>?,
        grantedAt: LocalDateTime,
        grantedBy: String
    )

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
