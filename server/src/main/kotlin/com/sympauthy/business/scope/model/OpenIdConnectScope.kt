package com.sympauthy.business.scope.model

import com.sympauthy.business.claim.model.OpenIdConnectClaimId

/**
 * Enumeration of scopes defined in the OpenID Connect specification that are supported by this application.
 *
 * @see <a href="https://openid.net/specs/openid-connect-core-1_0.html#ScopeClaims">Scope</a>
 */
enum class OpenIdConnectScope(
    val scope: String,
    /**
     * The claims an OpenID Connect provider returns when it is asked for this scope, as OpenID Connect Core
     * §5.4 lists them. An address's members are named one by one, since this server holds each as a claim of
     * its own rather than the `address` object the provider returns them in.
     */
    val claimIds: Set<String>
) {
    PROFILE(
        OpenIdConnectScopeId.PROFILE,
        setOf(
            OpenIdConnectClaimId.NAME, OpenIdConnectClaimId.FAMILY_NAME, OpenIdConnectClaimId.GIVEN_NAME,
            OpenIdConnectClaimId.MIDDLE_NAME, OpenIdConnectClaimId.NICKNAME, OpenIdConnectClaimId.PREFERRED_USERNAME,
            OpenIdConnectClaimId.PROFILE, OpenIdConnectClaimId.PICTURE, OpenIdConnectClaimId.WEBSITE,
            OpenIdConnectClaimId.GENDER, OpenIdConnectClaimId.BIRTHDATE, OpenIdConnectClaimId.ZONEINFO,
            OpenIdConnectClaimId.LOCALE, OpenIdConnectClaimId.UPDATED_AT
        )
    ),
    EMAIL(
        OpenIdConnectScopeId.EMAIL,
        setOf(OpenIdConnectClaimId.EMAIL, OpenIdConnectClaimId.EMAIL_VERIFIED)
    ),
    ADDRESS(
        OpenIdConnectScopeId.ADDRESS,
        setOf(
            OpenIdConnectClaimId.STREET_ADDRESS, OpenIdConnectClaimId.LOCALITY, OpenIdConnectClaimId.REGION,
            OpenIdConnectClaimId.POSTAL_CODE, OpenIdConnectClaimId.COUNTRY
        )
    ),
    PHONE(
        OpenIdConnectScopeId.PHONE,
        setOf(OpenIdConnectClaimId.PHONE_NUMBER, OpenIdConnectClaimId.PHONE_NUMBER_VERIFIED)
    );
}

/**
 * Return true if the scope id belongs to the [OpenIdConnectScope] defined in the OpenID Connect specification.
 */
fun String.isOpenIdConnectScope(): Boolean = OpenIdConnectScope.entries.any { it.scope == this }

object OpenIdConnectScopeId {
    const val PROFILE = "profile"
    const val EMAIL = "email"
    const val ADDRESS = "address"
    const val PHONE = "phone"
}
