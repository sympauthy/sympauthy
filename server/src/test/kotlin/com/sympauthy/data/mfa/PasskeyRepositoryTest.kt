package com.sympauthy.data.mfa

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.RepositoryFixture
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * A passkey is found by the credential id a browser names it by, a binary column compared as a whole, and only once
 * the account it belongs to exists.
 */
class PasskeyRepositoryTest {

    private val attestedCredentialData = byteArrayOf(1, 2, 3, 4, 5)

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `save - Round-trips the credential and where it lives`(database: Database) = withFixture(database) {
        val passkeys = repository<PasskeyRepository>()
        val userId = newUser()
        val credentialId = randomCredentialId()
        val id = savePasskey(userId, credentialId, attachment = "CROSS_PLATFORM")

        val stored = passkeys.findById(id)!!

        assertEquals(userId, stored.userId)
        assertArrayEquals(credentialId, stored.credentialId)
        assertArrayEquals(attestedCredentialData, stored.attestedCredentialData)
        assertEquals("CROSS_PLATFORM", stored.authenticatorAttachment)
        assertEquals(BASE_DATE, stored.creationDate)
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByCredentialIdAndSessionIdIsNull - Finds a passkey by its credential, once its account exists`(
        database: Database
    ) = withFixture(database) {
        val passkeys = repository<PasskeyRepository>()
        val committed = randomCredentialId()
        val provisional = randomCredentialId()
        val id = savePasskey(newUser(), committed)
        val session = newSession()
        savePasskey(newUser(sessionId = session.id), provisional, sessionId = session.id)

        assertEquals(id, passkeys.findByCredentialIdAndSessionIdIsNull(committed)?.id)
        assertNull(passkeys.findByCredentialIdAndSessionIdIsNull(provisional))
        assertNull(passkeys.findByCredentialIdAndSessionIdIsNull(randomCredentialId()))
    }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findUserIdsByUserIdIn - Answers each account among them holding a passkey once`(database: Database) =
        withFixture(database) {
            val passkeys = repository<PasskeyRepository>()
            val holder = newUser()
            val other = newUser()
            savePasskey(holder, randomCredentialId())
            savePasskey(holder, randomCredentialId())

            assertEquals(listOf(holder), passkeys.findUserIdsByUserIdIn(listOf(holder, other)))
            assertTrue(passkeys.existsByUserId(holder))
            assertFalse(passkeys.existsByUserId(other))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes the passkeys the session created for the account`(database: Database) =
        withFixture(database) {
            val passkeys = repository<PasskeyRepository>()
            val session = newSession()
            val userId = newUser(sessionId = session.id)
            val id = savePasskey(userId, randomCredentialId(), sessionId = session.id)

            assertEquals(1, passkeys.clearSessionId(userId, session.id!!))

            assertNull(passkeys.findById(id)!!.sessionId)
            assertEquals(id, passkeys.findByIdAndSessionIdIsNull(id)?.id)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `deleteByUserIdInAndSessionIdIsNotNull - Collects the provisional passkeys alone`(database: Database) =
        withFixture(database) {
            val passkeys = repository<PasskeyRepository>()
            val session = newSession()
            val userId = newUser(sessionId = session.id)
            savePasskey(userId, randomCredentialId(), sessionId = session.id)
            val committed = savePasskey(userId, randomCredentialId())

            assertEquals(1, passkeys.deleteByUserIdInAndSessionIdIsNotNull(listOf(userId)))

            assertEquals(listOf(committed), passkeys.findByUserId(userId).map { it.id })
        }

    private fun randomCredentialId(): ByteArray = UUID.randomUUID().toString().toByteArray()

    private suspend fun RepositoryFixture.savePasskey(
        userId: UUID,
        credentialId: ByteArray,
        attachment: String? = null,
        sessionId: UUID? = null
    ): UUID {
        val passkeys = repository<PasskeyRepository>()
        return passkeys.save(
            PasskeyEntity(
                userId = userId,
                credentialId = credentialId,
                attestedCredentialData = attestedCredentialData,
                authenticatorAttachment = attachment,
                creationDate = BASE_DATE,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { passkeys.deleteById(id) } }
    }
}
