package com.sympauthy.data.repository.flow.type.oauth2authorize

import com.sympauthy.data.model.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeEntity
import io.micronaut.data.annotation.Id
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import java.time.LocalDateTime
import java.util.*

interface InteractiveFlowSessionTypeOAuth2AuthorizeRepository :
    CoroutineCrudRepository<InteractiveFlowSessionTypeOAuth2AuthorizeEntity, UUID> {

    suspend fun findBySessionId(sessionId: UUID): InteractiveFlowSessionTypeOAuth2AuthorizeEntity?

    /**
     * Write the moment a credential of the session's account was proven, and the password it was where it
     * was one, and answer how many rows that moved — zero where the session has no OAuth2 record.
     *
     * It answers a count where its two scope-writing neighbours answer nothing, because nothing reads
     * the record back after it: a lost write there surfaces on the next `fetchOAuth2`, and a lost write
     * here would ship an authorization whose tokens silently state no `auth_time` at all.
     */
    suspend fun updateAuthenticationDate(
        @Id sessionId: UUID,
        authenticationDate: LocalDateTime,
        passwordId: UUID?
    ): Int

    /**
     * Write the password a credential proven earlier in the session turned out to be, and answer how many
     * rows that moved, for the reason [updateAuthenticationDate] answers one.
     */
    suspend fun updatePasswordId(
        @Id sessionId: UUID,
        passwordId: UUID
    ): Int

    suspend fun updateConsentedScopes(
        @Id sessionId: UUID,
        consentedScopes: List<String>?,
        consentedAt: LocalDateTime,
        consentedBy: String
    )

    suspend fun updateGrantedScopes(
        @Id sessionId: UUID,
        grantedScopes: List<String>?,
        grantedAt: LocalDateTime,
        grantedBy: String
    )

    suspend fun deleteBySessionIdIn(sessionIds: List<UUID>): Int
}
