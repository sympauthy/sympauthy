package com.sympauthy.data.mfa

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        val id = newPasskey(
            userId,
            credentialId = credentialId,
            attachment = "CROSS_PLATFORM",
            attestedCredentialData = attestedCredentialData
        )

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
        val id = newPasskey(newUser(), credentialId = committed)
        val session = newSession()
        newPasskey(newUser(sessionId = session.id), session.id, credentialId = provisional)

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
            newPasskey(holder)
            newPasskey(holder)

            assertEquals(listOf(holder), passkeys.findUserIdsByUserIdIn(listOf(holder, other)))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `clearSessionId - Promotes the passkeys the session created for the account`(database: Database) =
        withFixture(database) {
            val passkeys = repository<PasskeyRepository>()
            val session = newSession()
            val userId = newUser(sessionId = session.id)
            val id = newPasskey(userId, session.id)

            assertEquals(1, passkeys.clearSessionId(userId, session.id!!))

            assertNull(passkeys.findById(id)!!.sessionId)
            assertEquals(id, passkeys.findByIdAndSessionIdIsNull(id)?.id)
        }

    private fun randomCredentialId(): ByteArray = UUID.randomUUID().toString().toByteArray()
}
