package com.sympauthy.data.authorization

import com.sympauthy.data.BASE_DATE
import com.sympauthy.data.Database
import com.sympauthy.data.withFixture
import com.sympauthy.platform.database.unstorableTextOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.*

/**
 * The code handed back from an authorize request: the join reading it by the session that opened its grant,
 * and the exchange, the one write here two requests race over.
 */
class AuthorizationCodeRepositoryTest {

    private val code = "authorization-code-repository-test-code"
    private val otherCode = "authorization-code-repository-test-other-code"

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionId - Answer the code of the grant the session opened`(database: Database) =
        withFixture(database) {
            val codes = repository<AuthorizationCodeRepository>()
            val sessionId = UUID.randomUUID()
            val grantId = newGrant(newUser(), sessionId = sessionId)
            newCode(grantId, code)
            newCode(newGrant(newUser()), otherCode)

            assertEquals(code, codes.findBySessionId(sessionId)?.code)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findBySessionId - Answer null for a session whose grant holds no code`(database: Database) =
        withFixture(database) {
            val codes = repository<AuthorizationCodeRepository>()
            val sessionId = UUID.randomUUID()
            newGrant(newUser(), sessionId = sessionId)

            assertNull(codes.findBySessionId(sessionId))
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `findByCode - Refuse a code holding a NUL character before it is sent`(database: Database) =
        withFixture(database) {
            val codes = repository<AuthorizationCodeRepository>()

            val failure = runCatching { codes.findByCode("a\u0000b") }.exceptionOrNull()

            assertNotNull(failure?.unstorableTextOrNull())
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateExchangeDate - Write the date once, and on the code of that grant alone`(database: Database) =
        withFixture(database) {
            val codes = repository<AuthorizationCodeRepository>()
            val grantId = newGrant(newUser())
            val otherGrantId = newGrant(newUser())
            newCode(grantId, code)
            newCode(otherGrantId, otherCode)

            assertEquals(1, codes.updateExchangeDate(grantId, BASE_DATE))
            assertEquals(0, codes.updateExchangeDate(grantId, BASE_DATE.plusMinutes(1)))

            assertEquals(BASE_DATE, codes.findById(grantId)!!.exchangeDate)
            assertNull(codes.findById(otherGrantId)!!.exchangeDate)
        }

    @ParameterizedTest
    @EnumSource(Database::class)
    fun `updateExchangeDate - Wait for the exchange holding the code, and read the date it committed`(
        database: Database
    ) = withFixture(database) {
        val codes = repository<AuthorizationCodeRepository>()
        val grantId = newGrant(newUser())
        val otherGrantId = newGrant(newUser())
        newCode(grantId, code)
        newCode(otherGrantId, otherCode)

        holding("UPDATE authorization_codes SET exchange_date = LOCALTIMESTAMP WHERE grant_id = '$grantId'") {
            coroutineScope {
                val waiting = async(Dispatchers.IO) { codes.updateExchangeDate(grantId, BASE_DATE) }
                val elsewhere = async(Dispatchers.IO) { codes.updateExchangeDate(otherGrantId, BASE_DATE) }
                holdOpen()

                assertFalse(waiting.isCompleted, "The code was written while another exchange held it.")
                assertTrue(elsewhere.isCompleted, "A free code waited, so the wait was not about the code.")

                commit()
                assertEquals(0, waiting.await(), "The code was exchanged a second time.")
            }
        }
    }
}
