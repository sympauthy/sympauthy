package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.client.Client
import com.sympauthy.business.exception.BusinessException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.LocalDateTime
import com.sympauthy.expression.AuthenticationIsYoungerThanFunction.Companion.FUNCTION_NAME as AUTHENTICATION_IS_YOUNGER_THAN
import com.sympauthy.expression.ScopeIsConsentedFunction.Companion.FUNCTION_NAME as SCOPE_IS_CONSENTED
import com.sympauthy.expression.ScopeIsGrantedFunction.Companion.FUNCTION_NAME as SCOPE_IS_GRANTED

class ClaimAclTokenDoorsTest {

    private val manager = ClaimAclManager()

    private val client = Client(
        id = "client",
        secret = null,
        audience = Audience(id = "default", tokenAudience = "default"),
        allowedGrantTypes = emptySet(),
        authorizationFlow = null,
        allowedScopes = null
    )

    private fun claim(acl: ClaimAcl) = PersonalClaim(
        id = "phone_number",
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
        required = false,
        allowedValues = null,
        publishedIn = ClaimPublicationPlace.entries.toSet(),
        publishedInWhenRequested = emptySet(),
        acl = acl
    )

    private fun context(
        consentedScopes: List<String> = emptyList(),
        grantedScopes: List<String> = emptyList(),
        authenticationDate: LocalDateTime? = NOW,
        bound: Boolean = false,
        client: Client = this.client
    ) = ClaimAclContext(client, consentedScopes, grantedScopes, authenticationDate, bound)

    private fun consentedTo(scope: String) =
        ClaimAclExpression("$SCOPE_IS_CONSENTED(\"$scope\")", consentedScopes = setOf(scope))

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

    private companion object {
        val NOW: LocalDateTime = LocalDateTime.of(2026, 6, 1, 12, 0, 0)
    }
}
