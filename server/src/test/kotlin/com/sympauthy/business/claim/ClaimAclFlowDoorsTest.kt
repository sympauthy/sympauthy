package com.sympauthy.business.claim

import com.sympauthy.business.claim.ClaimAclFixture.claim
import com.sympauthy.business.claim.ClaimAclFixture.client
import com.sympauthy.business.claim.ClaimAclFixture.consentedTo
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClaimAclFlowDoorsTest {

    private val manager = ClaimAclManager()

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
