package com.sympauthy.config.auth

import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.password.PasswordRule
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigurationKeySegment.Companion.hyphenated
import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.ISSUER_KEY
import com.sympauthy.config.auth.AuthorizationCodeConfigurationProperties.Companion.AUTHORIZATION_CODE_KEY
import com.sympauthy.config.auth.ByPasswordConfigurationProperties.Companion.BY_PASSWORD_KEY
import com.sympauthy.config.auth.GrantConfigurationProperties.Companion.GRANT_KEY
import com.sympauthy.config.auth.InteractiveFlowConfigurationProperties.Companion.INTERACTIVE_FLOW_KEY
import com.sympauthy.config.auth.TokenConfigurationProperties.Companion.TOKEN_KEY
import com.sympauthy.config.claim.ClaimsConfig
import com.sympauthy.config.claim.EnabledClaimsConfig
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.TlsTermination
import com.sympauthy.config.validatePositiveDuration
import com.sympauthy.platform.wireName
import jakarta.inject.Singleton

@Singleton
class AuthConfigValidator {

    /**
     * An issuer that is not `https` is refused under `config.auth.issuer_not_https`, unless TLS ends nowhere, as
     * [termination] says.
     *
     * [deploymentTokenKeys] are the keys the deployment's own files wrote under `auth.token`, which is what
     * `refresh-expiration` is refused by while refresh is off: the `default` environment ships a lifetime there,
     * and a deployment cannot remove that line.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedAuthConfig,
        uncheckedClaimsConfig: ClaimsConfig,
        deploymentTokenKeys: Set<String>,
        termination: TlsTermination
    ): EnabledAuthConfig? {
        if (termination != TlsTermination.NONE && parsed.issuerUri != null && parsed.issuerUri.scheme != HTTPS) {
            ctx.addError(configExceptionOf(ISSUER_KEY, "config.auth.issuer_not_https", "issuer" to parsed.issuer!!))
        }

        // Validate identifier claims exist, are enabled, and are of a type an identifier can be compared in.
        val enabledClaimsConfig = uncheckedClaimsConfig as? EnabledClaimsConfig
        if (enabledClaimsConfig != null) {
            val enabledClaims = enabledClaimsConfig.claims
                .filterIsInstance<EnabledClaim>()
                .associateBy { it.id }
            parsed.identifierClaims.forEach { identifierClaimId ->
                val claim = enabledClaims[identifierClaimId]
                if (claim == null) {
                    ctx.addError(
                        configExceptionOf(
                            "$AUTH_KEY.identifier-claims",
                            "config.auth.identifier_claim.disabled",
                            "claim" to identifierClaimId
                        )
                    )
                } else if (!claim.dataType.canIdentify) {
                    // Which types may identify, and why the rest may not, is ClaimDataType.canIdentify.
                    ctx.addError(
                        configExceptionOf(
                            "$AUTH_KEY.identifier-claims",
                            "config.auth.identifier_claim.unidentifiable_type",
                            "claim" to identifierClaimId,
                            "type" to claim.dataType.wireName
                        )
                    )
                }
            }
        }

        // By-password auth requires identifier claims.
        if (parsed.byPasswordEnabled == true && parsed.identifierClaims.isEmpty()) {
            ctx.addError(
                configExceptionOf(
                    "$BY_PASSWORD_KEY.enabled",
                    "config.auth.by_password.no_identifier_claim"
                )
            )
        }

        val passwordRules = validatePasswordRules(ctx, parsed)

        validatePositiveDuration(ctx, "$TOKEN_KEY.access-expiration", parsed.accessExpiration)
        validatePositiveDuration(ctx, "$TOKEN_KEY.id-expiration", parsed.idExpiration)
        validatePositiveDuration(ctx, "$TOKEN_KEY.refresh-expiration", parsed.refreshExpiration)
        validateRefreshExpirationApplies(ctx, parsed, deploymentTokenKeys)
        validatePositiveDuration(ctx, "$AUTHORIZATION_CODE_KEY.expiration", parsed.authorizationCodeExpiration)
        validatePositiveDuration(ctx, "$INTERACTIVE_FLOW_KEY.expiration", parsed.interactiveFlowExpiration)
        validatePositiveDuration(ctx, "$GRANT_KEY.expiration", parsed.grantExpiration)

        if (ctx.hasErrors) return null
        return EnabledAuthConfig(
            issuer = parsed.issuer!!,
            token = TokenConfig(
                accessExpiration = parsed.accessExpiration!!,
                // An id token lives as long as the access token it is issued beside, unless a deployment says
                // otherwise.
                idExpiration = parsed.idExpiration ?: parsed.accessExpiration!!,
                refreshEnabled = parsed.refreshEnabled!!,
                refreshExpiration = parsed.refreshExpiration,
                dpopRequired = parsed.dpopRequired!!
            ),
            authorizationCode = AuthorizationCodeConfig(
                expiration = parsed.authorizationCodeExpiration!!
            ),
            interactiveFlow = InteractiveFlowConfig(
                expiration = parsed.interactiveFlowExpiration!!
            ),
            grant = GrantConfig(
                expiration = parsed.grantExpiration
            ),
            identifierClaims = parsed.identifierClaims,
            userMergingEnabled = parsed.userMergingEnabled!!,
            byPassword = ByPasswordConfig(
                enabled = parsed.byPasswordEnabled!!,
                passwordRules = passwordRules
            )
        )
    }

    /**
     * Record an error against the refresh lifetime a deployment wrote in [deploymentTokenKeys] while refresh is off,
     * under the spelling it was written in.
     *
     * A `refresh-enabled` that did not parse is refused already, and is neither on nor off here.
     */
    private fun validateRefreshExpirationApplies(
        ctx: ConfigParsingContext,
        parsed: ParsedAuthConfig,
        deploymentTokenKeys: Set<String>
    ) {
        if (parsed.refreshEnabled != false) return
        deploymentTokenKeys.filter { hyphenated(it) == "$TOKEN_KEY.refresh-expiration" }.forEach { key ->
            ctx.addError(configExceptionOf(key, "config.auth.token.refresh_expiration.unnecessary"))
        }
    }

    /**
     * Return the rules [parsed] holds a chosen password to, recording an error against each length key whose value
     * is refused.
     *
     * `min-length` is accepted while password sign-in is off, because the `default` environment ships it, and
     * `max-length` is refused there, because no environment does: `docs/standards/config-layer-code-standard.md`
     * holds both rules.
     */
    private fun validatePasswordRules(ctx: ConfigParsingContext, parsed: ParsedAuthConfig): List<PasswordRule> {
        val minLengthKey = "$BY_PASSWORD_KEY.min-length"
        val maxLengthKey = "$BY_PASSWORD_KEY.max-length"
        val minLength = parsed.byPasswordMinLength
        val maxLength = parsed.byPasswordMaxLength

        if (minLength != null && minLength < 1) {
            ctx.addError(configExceptionOf(minLengthKey, "config.auth.by_password.min_length.not_positive"))
        }
        if (maxLength != null && maxLength < 1) {
            ctx.addError(configExceptionOf(maxLengthKey, "config.auth.by_password.max_length.not_positive"))
        }
        // Null where `enabled` did not parse, which is refused already: such a switch is neither on nor off, and
        // asks neither rule below.
        val enabled = parsed.byPasswordEnabled
        if (maxLength != null && enabled == false) {
            ctx.addError(configExceptionOf(maxLengthKey, "config.auth.by_password.max_length.unnecessary"))
        }
        if (enabled == true && minLength != null && maxLength != null && maxLength >= 1 && minLength > maxLength) {
            ctx.addError(
                configExceptionOf(
                    minLengthKey,
                    "config.auth.by_password.min_exceeds_max",
                    "minLength" to "$minLength",
                    "maxLength" to "$maxLength"
                )
            )
        }

        return listOfNotNull(
            minLength?.let(PasswordRule::MinLength),
            maxLength?.let(PasswordRule::MaxLength)
        )
    }

    private companion object {
        const val HTTPS = "https"
    }
}
