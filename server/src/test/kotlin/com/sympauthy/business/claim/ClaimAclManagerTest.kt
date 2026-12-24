package com.sympauthy.business.claim

import com.sympauthy.business.claim.ClaimAclFixture.NOW
import com.sympauthy.business.claim.ClaimAclFixture.claim
import com.sympauthy.business.claim.ClaimAclFixture.client
import com.sympauthy.business.claim.ClaimAclFixture.consentedTo
import com.sympauthy.business.claim.ClaimAclFixture.context
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.token.WwwAuthenticateChallenge
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import com.sympauthy.expression.AuthenticationIsYoungerThanFunction.Companion.FUNCTION_NAME as AUTHENTICATION_IS_YOUNGER_THAN
import com.sympauthy.expression.ScopeIsConsentedFunction.Companion.FUNCTION_NAME as SCOPE_IS_CONSENTED
import com.sympauthy.expression.ScopeIsGrantedFunction.Companion.FUNCTION_NAME as SCOPE_IS_GRANTED
import com.sympauthy.expression.TokenIsBoundFunction.Companion.FUNCTION_NAME as TOKEN_IS_BOUND

class ClaimAclManagerTest {

    private val manager = ClaimAclManager()

    @Test
    fun `getPersonWriteChallenges - Name the scope the person did not consent to`() {
        val claim = claim(ClaimAcl.SHUT.copy(writableByPerson = consentedTo("profile:write")))

        val challenges = manager.getPersonWriteChallenges(claim, context(consentedScopes = listOf("profile")), NOW)

        assertEquals(listOf(WwwAuthenticateChallenge.InsufficientScope(listOf("profile:write"))), challenges)
    }

    @Test
    fun `getPersonWriteChallenges - Carry every condition that failed under an or`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$AUTHENTICATION_IS_YOUNGER_THAN("5m") || $TOKEN_IS_BOUND()""",
                    authenticationAges = setOf(Duration.ofMinutes(5)),
                    asksForBoundToken = true
                )
            )
        )

        val challenges = manager.getPersonWriteChallenges(
            claim, context(authenticationDate = NOW.minusHours(1), bound = false), NOW
        )

        assertEquals(
            listOf(
                WwwAuthenticateChallenge.InsufficientUserAuthentication(Duration.ofMinutes(5)),
                WwwAuthenticateChallenge.UnboundToken
            ),
            challenges
        )
    }

    @Test
    fun `getPersonWriteChallenges - Leave out a condition the token met`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$SCOPE_IS_CONSENTED("profile") && $TOKEN_IS_BOUND()""",
                    consentedScopes = setOf("profile"),
                    asksForBoundToken = true
                )
            )
        )

        val challenges = manager.getPersonWriteChallenges(
            claim, context(consentedScopes = listOf("profile"), bound = false), NOW
        )

        assertEquals(listOf(WwwAuthenticateChallenge.UnboundToken), challenges)
    }

    @Test
    fun `getPersonWriteChallenges - Demand the smallest of the ages refused`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$AUTHENTICATION_IS_YOUNGER_THAN("1h") && $AUTHENTICATION_IS_YOUNGER_THAN("5m")""",
                    authenticationAges = setOf(Duration.ofHours(1), Duration.ofMinutes(5))
                )
            )
        )

        val challenges = manager.getPersonWriteChallenges(claim, context(authenticationDate = null), NOW)

        assertEquals(listOf(WwwAuthenticateChallenge.InsufficientUserAuthentication(Duration.ofMinutes(5))), challenges)
    }

    @Test
    fun `getPersonWriteChallenges - Carry none for a condition no token is re-authorized into`() {
        val claim = claim(ClaimAcl.SHUT.copy(writableByPerson = ClaimAclExpression("""$SCOPE_IS_GRANTED("premium")""")))

        assertTrue(manager.getPersonWriteChallenges(claim, context(), NOW).isEmpty())
    }

    @Test
    fun `getPersonWriteChallenges - Name no scope the client may not be issued`() {
        val claim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$SCOPE_IS_CONSENTED("billing") || $SCOPE_IS_CONSENTED("profile:write")""",
                    consentedScopes = setOf("billing", "profile:write")
                )
            )
        )
        val context = context(client = client(allowedScopes = setOf(ConsentableUserScope("profile:write"))))

        val challenges = manager.getPersonWriteChallenges(claim, context, NOW)

        assertEquals(listOf(WwwAuthenticateChallenge.InsufficientScope(listOf("profile:write"))), challenges)
    }

    @Test
    fun `getPersonWriteChallenges - Carry none for a scope the client may not be issued`() {
        val claim = claim(ClaimAcl.SHUT.copy(writableByPerson = consentedTo("billing")))
        val context = context(client = client(allowedScopes = setOf(ConsentableUserScope("profile"))))

        assertTrue(manager.getPersonWriteChallenges(claim, context, NOW).isEmpty())
    }

    @Test
    fun `mergePersonWriteChallenges - Answer several claims with one challenge each token meeting satisfies`() {
        val profileClaim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$SCOPE_IS_CONSENTED("profile:write") && $AUTHENTICATION_IS_YOUNGER_THAN("1h")""",
                    consentedScopes = setOf("profile:write"),
                    authenticationAges = setOf(Duration.ofHours(1))
                )
            )
        )
        val addressClaim = claim(
            ClaimAcl.SHUT.copy(
                writableByPerson = ClaimAclExpression(
                    """$SCOPE_IS_CONSENTED("address:write") && $AUTHENTICATION_IS_YOUNGER_THAN("5m") && """ +
                        """$TOKEN_IS_BOUND()""",
                    consentedScopes = setOf("address:write"),
                    authenticationAges = setOf(Duration.ofMinutes(5)),
                    asksForBoundToken = true
                )
            )
        )

        val context = context(authenticationDate = NOW.minusDays(1))

        val challenges = manager.mergePersonWriteChallenges(
            listOf(profileClaim, addressClaim).map { manager.getPersonWriteChallenges(it, context, NOW) }
        )

        assertEquals(
            listOf(
                WwwAuthenticateChallenge.InsufficientScope(listOf("profile:write", "address:write")),
                WwwAuthenticateChallenge.InsufficientUserAuthentication(Duration.ofMinutes(5)),
                WwwAuthenticateChallenge.UnboundToken
            ),
            challenges
        )
    }

    @Test
    fun `mergePersonWriteChallenges - Name a scope two claims share once`() {
        val challenge = WwwAuthenticateChallenge.InsufficientScope(listOf("profile:write"))

        val challenges = manager.mergePersonWriteChallenges(listOf(listOf(challenge), listOf(challenge)))

        assertEquals(listOf(WwwAuthenticateChallenge.InsufficientScope(listOf("profile:write"))), challenges)
    }
}
