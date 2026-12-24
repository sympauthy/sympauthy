package com.sympauthy.api.admin

import com.sympauthy.api.admin.audience.AdminAudienceResource
import com.sympauthy.api.admin.audit.AdminAuditEventResource
import com.sympauthy.api.admin.claim.AdminClaimResource
import com.sympauthy.api.admin.client.AdminClientResource
import com.sympauthy.api.admin.flow.AdminInteractiveFlowSessionAllowableValuesTest
import com.sympauthy.api.admin.grant.AdminGrantDetailResource
import com.sympauthy.api.admin.grant.AdminGrantSummaryResource
import com.sympauthy.api.admin.invitation.AdminInvitationActorResource
import com.sympauthy.api.admin.invitation.AdminInvitationDetailResource
import com.sympauthy.api.admin.invitation.AdminInvitationSummaryResource
import com.sympauthy.api.admin.receiver.AdminReceiverResource
import com.sympauthy.api.admin.scope.AdminScopeResource
import com.sympauthy.api.admin.user.AdminConsentResource
import com.sympauthy.api.admin.user.AdminUserClaimResource
import com.sympauthy.api.admin.user.AdminUserDetailResource
import com.sympauthy.api.admin.user.AdminUserMfaMethodResource
import com.sympauthy.api.admin.user.AdminUserResource
import com.sympauthy.api.allowableValuesOf
import com.sympauthy.api.assertEveryStandardClaimGroupDescribed
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.audit.AuditStatus
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimKind
import com.sympauthy.business.claim.ClaimOrigin
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.collection.CollectionFieldType
import com.sympauthy.business.collection.CollectionOperator
import com.sympauthy.business.consent.ConsentRevokedBy
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.grant.GrantRevokedBy
import com.sympauthy.business.grant.GrantStatus
import com.sympauthy.business.invitation.InvitationActorKind
import com.sympauthy.business.invitation.InvitationStatus
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.scope.ScopeOrigin
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.business.user.UserStatus
import com.sympauthy.platform.wireName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.enums.EnumEntries
import kotlin.reflect.KClass

/**
 * Holds the sets the admin resources publish to the enums their mappers publish them from, the way
 * [AdminInteractiveFlowSessionAllowableValuesTest] does for the interactive flow session resources.
 */
class AdminAllowableValuesTest {

    @Test
    fun `Every claim data type is published where a claim's type is`() {
        assertPublished(ClaimDataType.entries, AdminClaimResource::class, "type")
        assertPublished(ClaimDataType.entries, AdminUserClaimResource::class, "type")
    }

    @Test
    fun `Every claim origin is published where a claim's origin is`() {
        assertPublished(ClaimOrigin.entries, AdminClaimResource::class, "origin")
        assertPublished(ClaimOrigin.entries, AdminUserClaimResource::class, "origin")
    }

    @Test
    fun `Every client kind is published on the client`() {
        assertPublished(ClientKind.entries, AdminClientResource::class, "kind")
    }

    @Test
    fun `Every first-party consent is published on the audience`() {
        assertPublished(FirstPartyConsent.entries, AdminAudienceResource::class, "firstPartyConsent")
    }

    @Test
    fun `Every claim kind is published where a claim's kind is`() {
        assertPublished(ClaimKind.entries, AdminClaimResource::class, "kind")
        assertPublished(ClaimKind.entries, AdminUserClaimResource::class, "kind")
    }

    @Test
    fun `Every place a claim is published in is published on the claim`() {
        assertPublished(ClaimPublicationPlace.entries, AdminClaimResource::class, "publishedIn")
    }

    @Test
    fun `Every scope type and origin is published on the scope`() {
        assertPublished(ScopeType.entries, AdminScopeResource::class, "type")
        assertPublished(ScopeOrigin.entries, AdminScopeResource::class, "origin")
    }

    @Test
    fun `Every user status is published where a user's status is`() {
        assertPublished(UserStatus.entries, AdminUserResource::class, "status")
        assertPublished(UserStatus.entries, AdminUserDetailResource::class, "status")
    }

    @Test
    fun `Every revoker of a consent is published on the consent`() {
        assertPublished(ConsentRevokedBy.entries, AdminConsentResource::class, "revokedBy")
    }

    @Test
    fun `Every invitation status is published on the invitation`() {
        assertPublished(InvitationStatus.entries, AdminInvitationSummaryResource::class, "status")
        assertPublished(InvitationStatus.entries, AdminInvitationDetailResource::class, "status")
    }

    @Test
    fun `Every kind of creator and revoker of an invitation is published as what acted on it`() {
        assertPublished(InvitationActorKind.entries, AdminInvitationActorResource::class, "kind")
    }

    @Test
    fun `Every MFA method type is published on a user's MFA method`() {
        assertPublished(MfaMethodType.entries, AdminUserMfaMethodResource::class, "type")
    }

    @Test
    fun `Every grant type is published on the client`() {
        assertPublished(GrantType.entries, AdminClientResource::class, "allowedGrantTypes")
    }

    @Test
    fun `Every status, grant type and revoker of a grant is published on the grant`() {
        listOf(AdminGrantSummaryResource::class, AdminGrantDetailResource::class).forEach { resource ->
            assertPublished(GrantStatus.entries, resource, "status")
            assertPublished(GrantRevokedBy.entries, resource, "revokedBy")
            assertEquals(
                GrantType.entries.filterNot { it == GrantType.REFRESH_TOKEN }.map { it.wireName }.toSet(),
                allowableValuesOf(resource, "grantType").toSet(),
                "${resource.simpleName}.grantType"
            )
        }
    }

    @Test
    fun `Every way scopes are granted and consented to is published on the grant`() {
        assertPublished(GrantedBy.entries, AdminGrantDetailResource::class, "grantedBy")
        assertPublished(ConsentedBy.entries, AdminGrantDetailResource::class, "consentedBy")
    }

    @Test
    fun `Every behaviour on a failed webhook call is published on the client`() {
        assertPublished(AuthorizationWebhookOnFailure.entries, AdminClientResource::class, "onFailure")
    }

    @Test
    fun `Every activity, outcome and failure detail is published on the security event`() {
        assertPublished(AuditActivity.entries, AdminAuditEventResource::class, "type")
        assertPublished(AuditStatus.entries, AdminAuditEventResource::class, "status")
        assertEquals(
            AuditFailure.entries.mapNotNull(AuditFailure::statusDetail).toSet(),
            allowableValuesOf(AdminAuditEventResource::class, "reason").toSet()
        )
    }

    @Test
    fun `Every callback is published on the receiver`() {
        assertPublished(Callback.entries, AdminReceiverResource::class, "callbacks")
    }

    @Test
    fun `Every field type and operator is published on a filter of the capabilities`() {
        assertPublished(CollectionFieldType.entries, AdminCollectionFilterResource::class, "type")
        assertPublished(CollectionOperator.entries, AdminCollectionFilterResource::class, "operators")
    }

    @Test
    fun `Every standard claim group is named where a claim's group is`() {
        assertEveryStandardClaimGroupDescribed(AdminClaimResource::class, AdminUserClaimResource::class)
    }

    private fun assertPublished(entries: EnumEntries<*>, resource: KClass<*>, property: String) {
        assertEquals(
            entries.map { it.wireName }.toSet(),
            allowableValuesOf(resource, property).toSet(),
            "${resource.simpleName}.$property"
        )
    }
}
