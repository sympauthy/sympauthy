package com.sympauthy.business.claim

import com.sympauthy.business.claim.ClaimAclFixture.NOW
import com.sympauthy.business.claim.ClaimAclFixture.claim
import com.sympauthy.business.claim.ClaimAclFixture.consentedTo
import com.sympauthy.business.claim.ClaimAclFixture.context
import com.sympauthy.business.exception.BusinessException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import com.sympauthy.expression.AuthenticationIsYoungerThanFunction.Companion.FUNCTION_NAME as AUTHENTICATION_IS_YOUNGER_THAN
import com.sympauthy.expression.ScopeIsConsentedFunction.Companion.FUNCTION_NAME as SCOPE_IS_CONSENTED
import com.sympauthy.expression.ScopeIsGrantedFunction.Companion.FUNCTION_NAME as SCOPE_IS_GRANTED

class ClaimAclTokenDoorsTest {

    private val manager = ClaimAclManager()

    @Test
    fun `canBeReadByClient - Open the door in a context its expression is true for`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                readableByClient = ClaimAclExpression(
                    """$SCOPE_IS_CONSENTED("profile") || $SCOPE_IS_GRANTED("users:claims:read")""",
                    consentedScopes = setOf("profile")
                )
            )
        )

        assertTrue(manager.getTokenDoors(context(consentedScopes = listOf("profile")), NOW).canBeReadByClient(claim))
        assertTrue(
            manager.getTokenDoors(context(grantedScopes = listOf("users:claims:read")), NOW).canBeReadByClient(claim)
        )
        assertFalse(manager.getTokenDoors(context(consentedScopes = listOf("email")), NOW).canBeReadByClient(claim))
    }

    @Test
    fun `canBeReadByPerson - Keep a door shut that no expression opens`() {
        val claim = claim(ClaimAcl.SHUT.copy(readableByClient = ClaimAclExpression("true")))

        assertFalse(manager.getTokenDoors(context(), NOW).canBeReadByPerson(claim))
    }

    @Test
    fun `canBeWrittenByPerson - Read only the door it is asked about`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                readableByPerson = consentedTo("profile"),
                writableByPerson = consentedTo("profile:write")
            )
        )
        val readOnly = context(consentedScopes = listOf("profile"))

        assertTrue(manager.getTokenDoors(readOnly, NOW).canBeReadByPerson(claim))
        assertFalse(manager.getTokenDoors(readOnly, NOW).canBeWrittenByPerson(claim))
        assertTrue(
            manager.getTokenDoors(context(consentedScopes = listOf("profile:write")), NOW).canBeWrittenByPerson(claim)
        )
    }

    @Test
    fun `canBeWrittenByPerson - Answer from the age the expression names`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$AUTHENTICATION_IS_YOUNGER_THAN("5m")""",
                    authenticationAges = setOf(Duration.ofMinutes(5))
                )
            )
        )

        assertTrue(
            manager.getTokenDoors(context(authenticationDate = NOW.minusMinutes(4)), NOW).canBeWrittenByPerson(claim)
        )
        assertFalse(
            manager.getTokenDoors(context(authenticationDate = NOW.minusMinutes(6)), NOW).canBeWrittenByPerson(claim)
        )
    }

    @Test
    fun `canBeReadByClient - Fail as the server's own failure where an accepted expression no longer evaluates`() {
        val claim = claim(ClaimAcl.SHUT.copy(readableByClient = ClaimAclExpression("1 + 1")))

        val exception = assertThrows<BusinessException> {
            manager.getTokenDoors(context(), NOW).canBeReadByClient(claim)
        }

        assertEquals("expression.evaluate.invalid_return", exception.detailsId)
        assertFalse(exception.recoverable)
    }
}
