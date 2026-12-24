package com.sympauthy.config.provider

import com.sympauthy.business.provider.ProviderUserInfoPathKey
import com.sympauthy.business.provider.ProviderUserInfoPathKey.SUB
import com.sympauthy.business.scope.OpenIdConnectScope
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.provider.ProviderConfigurationProperties.Companion.PROVIDERS_KEY
import com.sympauthy.config.refuseHealthReservedIdentifier
import com.sympauthy.config.refuseReservedIdentifier
import jakarta.inject.Singleton

@Singleton
class ProvidersConfigValidator {

    /**
     * Build the providers the deployment configured. Each must be able to assert every claim of
     * [requiredIdentifierClaims] — the identifier claims, where `auth.user-merging-enabled` is set, since an
     * existing account is found by them, and empty otherwise — an OAuth2 provider by a path in its user info,
     * and an OpenID Connect one by requesting the scope OpenID Connect Core §5.4 returns the claim under.
     *
     * A path in an OAuth2 provider's user info must name one member: a claim holds one value, and a path that may
     * match several, through a wildcard, a filter, a deep scan or a slice, answers a list instead.
     *
     * A claim no scope of OpenID Connect Core §5.4 returns is not checked on an OpenID Connect provider: which
     * scope of that provider yields it, if any, is the provider's own to say.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedProviderConfig>,
        requiredIdentifierClaims: List<String>
    ): List<ProviderConfig> {
        return parsed.mapNotNull { provider ->
            validateProvider(ctx, provider, requiredIdentifierClaims)
        }
    }

    private fun validateProvider(
        ctx: ConfigParsingContext,
        parsed: ParsedProviderConfig,
        requiredIdentifierClaims: List<String>
    ): ProviderConfig? {
        val subCtx = ctx.child()
        val keyPrefix = "$PROVIDERS_KEY.${parsed.id}"

        subCtx.refuseReservedIdentifier(keyPrefix, parsed.id)
        subCtx.refuseHealthReservedIdentifier(keyPrefix, parsed.id)

        // Validate auth section present.
        if (!parsed.hasOidc && !parsed.hasOAuth2) {
            subCtx.addError(configExceptionOf(keyPrefix, "config.auth.missing"))
            ctx.merge(subCtx)
            return null
        }

        // Build auth config.
        val auth: ProviderAuthInputConfig? = if (parsed.hasOidc) {
            if (parsed.oidcClientId != null && parsed.oidcClientSecret != null && parsed.oidcIssuer != null) {
                ProviderOpenIdConnectInputConfig(
                    clientId = parsed.oidcClientId,
                    clientSecret = parsed.oidcClientSecret,
                    scopes = parsed.oidcScopes,
                    issuer = parsed.oidcIssuer
                )
            } else null
        } else {
            if (parsed.oauth2ClientId != null && parsed.oauth2ClientSecret != null &&
                parsed.oauth2AuthorizationUri != null && parsed.oauth2TokenUri != null
            ) {
                ProviderOAuth2InputConfig(
                    clientId = parsed.oauth2ClientId,
                    clientSecret = parsed.oauth2ClientSecret,
                    scopes = parsed.oauth2Scopes,
                    authorizationUri = parsed.oauth2AuthorizationUri,
                    tokenUri = parsed.oauth2TokenUri
                )
            } else null
        }

        // Validate user info for OAuth2 providers.
        val userInfo = if (auth is ProviderOAuth2InputConfig) {
            if (!parsed.hasUserInfo) {
                subCtx.addError(configExceptionOf("$keyPrefix.user-info", "config.provider.user_info.missing"))
                null
            } else if (parsed.userInfoUri != null && parsed.userInfoPaths != null) {
                // Validate required path keys.
                if (parsed.userInfoPaths[SUB] == null) {
                    subCtx.addError(
                        configExceptionOf("$keyPrefix.user-info.paths", "config.provider.user_info.missing_subject_key")
                    )
                }
                parsed.userInfoPaths
                    .filterValues { path -> !path.isDefinite }
                    .forEach { (pathKey, _) ->
                        subCtx.addError(
                            configExceptionOf(
                                "$keyPrefix.user-info.paths.${pathKey.name.lowercase()}",
                                "config.provider.user_info.indefinite_path"
                            )
                        )
                    }
                requiredIdentifierClaims
                    .filter { claimId -> getUserInfoPathKeyOrNull(claimId)?.let(parsed.userInfoPaths::get) == null }
                    .forEach { claimId ->
                        subCtx.addError(
                            configExceptionOf(
                                "$keyPrefix.user-info.paths",
                                "config.provider.user_info.missing_identifier_claim_key",
                                "claim" to claimId
                            )
                        )
                    }
                if (subCtx.hasErrors) null
                else com.sympauthy.business.provider.config.ProviderUserInfoConfig(
                    uri = parsed.userInfoUri,
                    paths = parsed.userInfoPaths
                )
            } else null
        } else null

        if (auth is ProviderOpenIdConnectInputConfig) {
            requiredIdentifierClaims
                .mapNotNull { claimId -> getScopeOrNull(claimId)?.let { claimId to it.scope } }
                .filter { (_, scope) -> scope !in auth.scopes }
                .forEach { (claimId, scope) ->
                    subCtx.addError(
                        configExceptionOf(
                            "$keyPrefix.oidc.scopes",
                            "config.provider.oidc.missing_identifier_claim_scope",
                            "claim" to claimId,
                            "scope" to scope
                        )
                    )
                }
        }

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.name == null || auth == null) return null

        return ProviderConfig(
            id = parsed.id,
            name = parsed.name,
            auth = auth,
            userInfo = userInfo
        )
    }

    /**
     * The user info path an OAuth2 provider maps the claim [claimId] under, or null where the claim is not one
     * of the OpenID Connect claims a path can be configured for.
     */
    private fun getUserInfoPathKeyOrNull(claimId: String): ProviderUserInfoPathKey? {
        return ProviderUserInfoPathKey.entries.firstOrNull { it.name.lowercase() == claimId }
    }

    /**
     * The scope an OpenID Connect provider returns the claim [claimId] under, or null where it returns it under
     * none.
     */
    private fun getScopeOrNull(claimId: String): OpenIdConnectScope? {
        return OpenIdConnectScope.entries.firstOrNull { claimId in it.claimIds }
    }
}
