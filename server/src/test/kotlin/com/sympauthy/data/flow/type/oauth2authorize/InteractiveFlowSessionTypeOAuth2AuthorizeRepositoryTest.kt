package com.sympauthy.data.flow.type.oauth2authorize

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The authorize request a session was opened for. Its key is the session's own identifier rather than a
 * generated one, so an insert has to carry it, and its two scope updates are handed a `List` for a
 * column the entity reads back as an `Array`.
 */
class InteractiveFlowSessionTypeOAuth2AuthorizeRepositoryTest {

    private val clientId = "interactive-flow-session-oauth2-repository-test-client"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Carries the assigned key and round-trips the scope arrays`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()

            saveRecord(session.id!!, requestedScopes = arrayOf("openid", "profile"))

            val stored = records.findById(session.id!!)
            assertNotNull(stored)
            assertEquals(session.id, stored!!.sessionId)
            assertArrayEquals(arrayOf("openid", "profile"), stored.requestedScopes)
            assertEquals(clientId, stored.clientId)
            assertEquals("S256", stored.codeChallengeMethod)
        }

    /** A failed authorize request keeps its state without a client, a redirect uri or any scope decision. */
    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips a record whose optional columns are all absent`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()

            records.save(InteractiveFlowSessionTypeOAuth2AuthorizeEntity(sessionId = session.id!!))
            deleteOnEnd { records.deleteBySessionIdIn(listOf(session.id!!)) }

            val stored = records.findById(session.id!!)
            assertNotNull(stored)
            assertNull(stored!!.clientId)
            assertNull(stored.redirectUri)
            assertNull(stored.consentedScopes)
            assertNull(stored.grantedScopes)
            assertNull(stored.invitationId)
            assertArrayEquals(emptyArray<String>(), stored.requestedScopes)
            assertArrayEquals(emptyArray<String>(), stored.requestedIdTokenClaims)
            assertArrayEquals(emptyArray<String>(), stored.requestedUserinfoClaims)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the asked-for claim arrays`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()

            saveRecord(
                session.id!!,
                requestedIdTokenClaims = arrayOf("loyalty_tier"),
                requestedUserinfoClaims = arrayOf("shoe_size", "loyalty_tier")
            )

            val stored = records.findById(session.id!!)
            assertNotNull(stored)
            assertArrayEquals(arrayOf("loyalty_tier"), stored!!.requestedIdTokenClaims)
            assertArrayEquals(arrayOf("shoe_size", "loyalty_tier"), stored.requestedUserinfoClaims)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionId - Finds the record of the session`(database: Database) = withFixture(database) {
        val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
        val session = newSession()
        val other = newSession()
        saveRecord(session.id!!)

        assertEquals(session.id, records.findBySessionId(session.id!!)?.sessionId)
        assertNull(records.findBySessionId(other.id!!))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateConsentedScopes - Writes the list into the array column`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()
            saveRecord(session.id!!)
            val consentedAt = BASE_DATE.plusMinutes(1)

            records.updateConsentedScopes(session.id!!, listOf("openid", "email"), consentedAt, "end-user")

            val stored = records.findById(session.id!!)!!
            assertArrayEquals(arrayOf("openid", "email"), stored.consentedScopes)
            assertEquals(consentedAt, stored.consentedAt)
            assertEquals("end-user", stored.consentedBy)
            assertNull(stored.grantedScopes)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateAuthenticationDate - Writes the moment and the password proven`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()
            val other = newSession()
            saveRecord(session.id!!)
            saveRecord(other.id!!)
            val authenticationDate = BASE_DATE.plusMinutes(3)
            val passwordId = UUID.randomUUID()
            val passkeyId = UUID.randomUUID()

            records.updateAuthenticationDate(session.id!!, authenticationDate, passwordId, passkeyId)

            assertEquals(authenticationDate, records.findById(session.id!!)!!.authenticationDate)
            assertEquals(passwordId, records.findById(session.id!!)!!.passwordId)
            assertEquals(passkeyId, records.findById(session.id!!)!!.passkeyId)
            assertNull(records.findById(other.id!!)!!.authenticationDate)
            assertNull(records.findById(other.id!!)!!.passwordId)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updatePasswordId - Writes the password over the one proven before`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()
            saveRecord(session.id!!)
            records.updateAuthenticationDate(session.id!!, BASE_DATE, null, null)
            val passwordId = UUID.randomUUID()

            assertEquals(1, records.updatePasswordId(session.id!!, passwordId))

            assertEquals(passwordId, records.findById(session.id!!)!!.passwordId)
            assertEquals(BASE_DATE, records.findById(session.id!!)!!.authenticationDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateGrantedScopes - Writes the list into the array column`(database: Database) =
        withFixture(database) {
            val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
            val session = newSession()
            saveRecord(session.id!!)
            val grantedAt = BASE_DATE.plusMinutes(2)

            records.updateGrantedScopes(session.id!!, listOf("admin"), grantedAt, "rule")

            val stored = records.findById(session.id!!)!!
            assertArrayEquals(arrayOf("admin"), stored.grantedScopes)
            assertEquals(grantedAt, stored.grantedAt)
            assertEquals("rule", stored.grantedBy)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteBySessionIdIn - Removes the records and counts them`(database: Database) = withFixture(database) {
        val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
        val deleted = newSession()
        val kept = newSession()
        saveRecord(deleted.id!!)
        saveRecord(kept.id!!)

        val count = records.deleteBySessionIdIn(listOf(deleted.id!!))

        assertEquals(1, count)
        assertNull(records.findBySessionId(deleted.id!!))
        assertNotNull(records.findBySessionId(kept.id!!))
    }

    private suspend fun RepositoryFixture.saveRecord(
        sessionId: UUID,
        requestedScopes: Array<String> = arrayOf("openid"),
        requestedIdTokenClaims: Array<String> = emptyArray(),
        requestedUserinfoClaims: Array<String> = emptyArray()
    ) {
        val records = repository<InteractiveFlowSessionTypeOAuth2AuthorizeRepository>()
        records.save(
            InteractiveFlowSessionTypeOAuth2AuthorizeEntity(
                sessionId = sessionId,
                clientId = clientId,
                redirectUri = "https://example.org/callback",
                requestedScopes = requestedScopes,
                requestedIdTokenClaims = requestedIdTokenClaims,
                requestedUserinfoClaims = requestedUserinfoClaims,
                state = null,
                nonce = "nonce",
                codeChallenge = "challenge",
                codeChallengeMethod = "S256"
            )
        )
        deleteOnEnd { records.deleteBySessionIdIn(listOf(sessionId)) }
    }
}
