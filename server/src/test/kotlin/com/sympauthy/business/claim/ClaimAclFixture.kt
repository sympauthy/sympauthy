package com.sympauthy.business.claim

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.scope.EnabledScope
import java.time.LocalDateTime
import com.sympauthy.expression.ScopeIsConsentedFunction.Companion.FUNCTION_NAME as SCOPE_IS_CONSENTED

/**
 * The client, the claim and the context the tests of a claim's ACL read its doors in.
 */
object ClaimAclFixture {

    val NOW: LocalDateTime = LocalDateTime.of(2026, 6, 1, 12, 0, 0)

    val client = client(allowedScopes = null)

    fun client(allowedScopes: Set<EnabledScope>?) = Client(
        id = "client",
        secret = null,
        audience = Audience(id = "default", tokenAudience = "default", firstPartyConsent = FirstPartyConsent.AUTOMATIC),
        allowedGrantTypes = emptySet(),
        authorizationFlow = null,
        allowedScopes = allowedScopes,
        kind = ClientKind.FIRST_PARTY
    )

    fun claim(acl: ClaimAcl) = PersonalClaim(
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

    fun context(
        consentedScopes: List<String> = emptyList(),
        grantedScopes: List<String> = emptyList(),
        authenticationDate: LocalDateTime? = NOW,
        bound: Boolean = false,
        client: Client = this.client
    ) = ClaimAclContext(client, consentedScopes, grantedScopes, authenticationDate, bound)

    fun consentedTo(scope: String) =
        ClaimAclExpression("$SCOPE_IS_CONSENTED(\"$scope\")", consentedScopes = setOf(scope))
}
