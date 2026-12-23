package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.client.Client
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import com.sympauthy.expression.ScopeIsConsentedFunction.Companion.FUNCTION_NAME as SCOPE_IS_CONSENTED

class ClaimAclFlowDoorsTest {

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

    private fun consentedTo(scope: String) =
        ClaimAclExpression("$SCOPE_IS_CONSENTED(\"$scope\")", consentedScopes = setOf(scope))

    @Test
    fun `isCollectedInFlow - Answer from the consent the flow carries`() {
        val claim = claim(ClaimAcl.SHUT.copy(collectedInFlow = consentedTo("profile")))

        assertTrue(manager.getFlowDoors(client, listOf("profile")).isCollectedInFlow(claim))
        assertFalse(manager.getFlowDoors(client, listOf("email")).isCollectedInFlow(claim))
    }

    @Test
    fun `isCollectedInFlow - Never collect a generated claim`() {
        val claim = GeneratedClaim(
            id = "sub",
            verifiedId = null,
            dataType = ClaimDataType.STRING,
            group = null,
            publishedIn = emptySet(),
            acl = ClaimAcl.SHUT.copy(collectedInFlow = ClaimAclExpression("true"))
        )

        assertFalse(manager.getFlowDoors(client, emptyList()).isCollectedInFlow(claim))
    }
}
