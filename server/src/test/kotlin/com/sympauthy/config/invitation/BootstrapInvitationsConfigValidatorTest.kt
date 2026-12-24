package com.sympauthy.config.invitation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.PersonalClaim
import com.sympauthy.config.ConfigParsingContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BootstrapInvitationsConfigValidatorTest {

    private val validator = BootstrapInvitationsConfigValidator()

    private val audiencesById = mapOf(
        "default" to Audience(
            id = "default",
            tokenAudience = "default",
            invitationEnabled = true,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        ),
        "billing" to Audience(
            id = "billing",
            tokenAudience = "billing",
            invitationEnabled = true,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        ),
        "closed" to Audience(
            id = "closed",
            tokenAudience = "closed",
            invitationEnabled = false,
            firstPartyConsent = FirstPartyConsent.AUTOMATIC
        )
    )

    private fun claim(id: String, audienceId: String? = null) = PersonalClaim(
        id = id,
        verifiedId = null,
        dataType = ClaimDataType.STRING,
        group = null,
        required = false,
        allowedValues = null,
        audienceId = audienceId,
        publishedIn = ClaimPublicationPlace.entries.toSet(),
        publishedInWhenRequested = emptySet(),
        acl = ClaimAcl(
            collectedInFlow = ClaimAclExpression("true"),
            readableByPerson = ClaimAclExpression("true"),
            writableByPerson = null,
            readableByClient = ClaimAclExpression("true"),
            writableByClient = null
        )
    )

    private fun properties(audience: String?, claims: Map<String, String>?, lockedClaims: List<String>?) =
        BootstrapInvitationConfigurationProperties("first-admin").apply {
            this.audience = audience
            this.claims = claims
            this.lockedClaims = lockedClaims
        }

    private fun validate(
        audience: String?,
        claims: Map<String, String>?,
        enabledClaims: List<EnabledClaim>,
        lockedClaims: List<String>? = null
    ): Pair<ConfigParsingContext, List<BootstrapInvitation>> {
        val ctx = ConfigParsingContext()
        val result = validator.validate(
            ctx, listOf(properties(audience, claims, lockedClaims)), audiencesById, enabledClaims
        )
        return ctx to result
    }

    @Test
    fun `validate - Refuse an audience that does not enable invitations`() {
        val (ctx, result) = validate(audience = "closed", claims = null, enabledClaims = emptyList())

        assertEquals(
            listOf("config.bootstrap_invitation.audience.invitation_disabled"),
            ctx.errors.map { it.messageId }
        )
        assertEquals(listOf("invitations.first-admin.audience"), ctx.errors.map { it.key })
        assertTrue(result.isEmpty())
    }

    @Test
    fun `validate - Refuse a claim restricted to another audience`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("custom_tier" to "gold"),
            enabledClaims = listOf(claim("custom_tier", audienceId = "billing"))
        )

        assertTrue(ctx.hasErrors)
        assertEquals(
            listOf("config.bootstrap_invitation.claim_of_another_audience"),
            ctx.errors.map { it.messageId }
        )
        assertEquals(listOf("invitations.first-admin.claims.custom_tier"), ctx.errors.map { it.key })
        assertTrue(result.isEmpty())
    }

    @Test
    fun `validate - Accept a claim restricted to the invitation's own audience`() {
        val (ctx, result) = validate(
            audience = "billing",
            claims = mapOf("custom_tier" to "gold"),
            enabledClaims = listOf(claim("custom_tier", audienceId = "billing"))
        )

        assertFalse(ctx.hasErrors)
        assertEquals(mapOf("custom_tier" to "gold"), result.single().claims)
    }

    @Test
    fun `validate - Accept a claim restricted to no audience`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("custom_region" to "eu-west"),
            enabledClaims = listOf(claim("custom_region"))
        )

        assertFalse(ctx.hasErrors)
        assertEquals(mapOf("custom_region" to "eu-west"), result.single().claims)
    }

    @Test
    fun `validate - Report the unknown claim rather than its audience`() {
        val (ctx, _) = validate(
            audience = "default",
            claims = mapOf("custom_tier" to "gold"),
            enabledClaims = emptyList()
        )

        assertEquals(
            listOf("config.bootstrap_invitation.unknown_claim"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Ask no audience question of an invitation that named none`() {
        val (ctx, _) = validate(
            audience = null,
            claims = mapOf("custom_tier" to "gold"),
            enabledClaims = listOf(claim("custom_tier", audienceId = "billing"))
        )

        assertEquals(listOf("config.missing"), ctx.errors.map { it.messageId })
    }

    @Test
    fun `validate - Match a claim key Micronaut normalized`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("is-sympauthy-admin" to "true"),
            enabledClaims = listOf(claim("is_sympauthy_admin"))
        )

        assertFalse(ctx.hasErrors)
        assertEquals(mapOf("is_sympauthy_admin" to "true"), result.single().claims)
    }

    @Test
    fun `validate - Carry the audience the invitation names, as the configuration declares it`() {
        val (ctx, result) = validate(audience = "billing", claims = null, enabledClaims = emptyList())

        assertFalse(ctx.hasErrors)
        assertSame(audiencesById.getValue("billing"), result.single().audience)
    }

    @Test
    fun `validate - Refuse an audience the configuration does not declare`() {
        val (ctx, result) = validate(audience = "no-such-audience", claims = null, enabledClaims = emptyList())

        assertEquals(listOf("config.bootstrap_invitation.audience.not_found"), ctx.errors.map { it.messageId })
        assertTrue(result.isEmpty())
    }

    @Test
    fun `validate - Carry no claim when none is configured`() {
        val (ctx, result) = validate(audience = "default", claims = null, enabledClaims = emptyList())

        assertFalse(ctx.hasErrors)
        assertNull(result.single().claims)
    }
    @Test
    fun `validate - Resolve a locked claim to the claim it names`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("is-sympauthy-admin" to "true", "given-name" to "Jane"),
            enabledClaims = listOf(claim("is_sympauthy_admin"), claim("given_name")),
            lockedClaims = listOf("is_sympauthy_admin")
        )

        assertFalse(ctx.hasErrors)
        assertEquals(listOf("is_sympauthy_admin"), result.single().lockedClaims)
    }

    @Test
    fun `validate - Lock nothing when locked-claims is absent`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("given_name" to "Jane"),
            enabledClaims = listOf(claim("given_name"))
        )

        assertFalse(ctx.hasErrors)
        assertEquals(emptyList<String>(), result.single().lockedClaims)
    }

    @Test
    fun `validate - Refuse a locked claim the invitation does not pre-assign`() {
        val (ctx, result) = validate(
            audience = "default",
            claims = mapOf("given_name" to "Jane"),
            enabledClaims = listOf(claim("given_name"), claim("phone_number")),
            lockedClaims = listOf("phone_number")
        )

        assertEquals(
            listOf("config.bootstrap_invitation.locked_claim_not_assigned"),
            ctx.errors.map { it.messageId }
        )
        assertEquals(listOf("invitations.first-admin.locked-claims[0]"), ctx.errors.map { it.key })
        assertTrue(result.isEmpty())
    }

    @Test
    fun `validate - Refuse a locked claim pre-assigned a blank value`() {
        val (ctx, _) = validate(
            audience = "default",
            claims = mapOf("given_name" to " "),
            enabledClaims = listOf(claim("given_name")),
            lockedClaims = listOf("given_name")
        )

        assertEquals(
            listOf("config.bootstrap_invitation.locked_claim_not_assigned"),
            ctx.errors.map { it.messageId }
        )
    }
}
