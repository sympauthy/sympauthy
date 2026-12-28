package com.sympauthy.config.auth

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.AUTH_KEY
import com.sympauthy.config.auth.AuthConfigurationProperties.Companion.ISSUER_KEY
import com.sympauthy.config.auth.AuthorizationCodeConfigurationProperties.Companion.AUTHORIZATION_CODE_KEY
import com.sympauthy.config.auth.ByPasswordConfigurationProperties.Companion.BY_PASSWORD_KEY
import com.sympauthy.config.auth.GrantConfigurationProperties.Companion.GRANT_KEY
import com.sympauthy.config.auth.InteractiveFlowConfigurationProperties.Companion.INTERACTIVE_FLOW_KEY
import com.sympauthy.config.auth.TokenConfigurationProperties.Companion.TOKEN_KEY
import jakarta.inject.Singleton
import java.net.URI
import java.time.Duration

data class ParsedAuthConfig(
    /**
     * The issuer as written, which is what a token carries.
     */
    val issuer: String?,
    /**
     * The issuer read as a URL, null where it is no `http` or `https` URL naming a host.
     */
    val issuerUri: URI?,
    val accessExpiration: Duration?,
    val idExpiration: Duration?,
    val refreshEnabled: Boolean?,
    val refreshExpiration: Duration?,
    val dpopRequired: Boolean?,
    val authorizationCodeExpiration: Duration?,
    val interactiveFlowExpiration: Duration?,
    val grantExpiration: Duration?,
    val identifierClaims: List<String>,
    val userMergingEnabled: Boolean?,
    val byPasswordEnabled: Boolean?,
    val byPasswordMinLength: Int?,
    val byPasswordMaxLength: Int?
)

@Singleton
class AuthConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: AuthConfigurationProperties,
        tokenProperties: TokenConfigurationProperties?,
        authorizationCodeProperties: AuthorizationCodeConfigurationProperties?,
        interactiveFlowProperties: InteractiveFlowConfigurationProperties?,
        grantProperties: GrantConfigurationProperties?,
        byPasswordProperties: ByPasswordConfigurationProperties?
    ): ParsedAuthConfig {
        val issuer = ctx.parse {
            parser.getStringOrThrow(properties, ISSUER_KEY, AuthConfigurationProperties::issuer)
        }
        val issuerUri = issuer?.let {
            ctx.parse { parser.getAbsoluteUriOrThrow(properties, ISSUER_KEY, AuthConfigurationProperties::issuer) }
        }

        val accessExpiration = ctx.parse {
            tokenProperties?.let {
                parser.getDurationOrThrow(
                    it,
                    "$TOKEN_KEY.access-expiration",
                    TokenConfigurationProperties::accessExpiration
                )
            }
        }

        val idExpiration = ctx.parse {
            tokenProperties?.let {
                parser.getDuration(it, "$TOKEN_KEY.id-expiration", TokenConfigurationProperties::idExpiration)
            }
        }

        val refreshEnabled = ctx.parse {
            tokenProperties?.let {
                parser.getBooleanOrThrow(it, "$TOKEN_KEY.refresh-enabled", TokenConfigurationProperties::refreshEnabled)
            }
        }

        val refreshExpiration = ctx.parse {
            tokenProperties?.let {
                parser.getDuration(it, "$TOKEN_KEY.refresh-expiration", TokenConfigurationProperties::refreshExpiration)
            }
        }

        val dpopRequired = ctx.parse {
            tokenProperties?.let {
                parser.getBooleanOrThrow(it, "$TOKEN_KEY.dpop-required", TokenConfigurationProperties::dpopRequired)
            }
        }

        val authorizationCodeExpiration = ctx.parse {
            authorizationCodeProperties?.let {
                parser.getDurationOrThrow(
                    it, "$AUTHORIZATION_CODE_KEY.expiration",
                    AuthorizationCodeConfigurationProperties::expiration
                )
            }
        }

        val interactiveFlowExpiration = ctx.parse {
            interactiveFlowProperties?.let {
                parser.getDurationOrThrow(
                    it, "$INTERACTIVE_FLOW_KEY.expiration",
                    InteractiveFlowConfigurationProperties::expiration
                )
            }
        }

        val grantExpiration = ctx.parse {
            grantProperties?.let {
                parser.getDuration(it, "$GRANT_KEY.expiration", GrantConfigurationProperties::expiration)
            }
        }

        val identifierClaims = properties.identifierClaims
            ?.mapIndexedNotNull { index, value ->
                val key = "$AUTH_KEY.identifier-claims[$index]"
                ctx.parse { parser.getStringOrThrow(properties, key) { value } }
            }
            ?: emptyList()

        val userMergingEnabled = ctx.parse {
            parser.getBooleanOrThrow(
                properties, "$AUTH_KEY.user-merging-enabled",
                AuthConfigurationProperties::userMergingEnabled
            )
        }

        val byPasswordEnabled = ctx.parse {
            byPasswordProperties?.let {
                parser.getBooleanOrThrow(it, "$BY_PASSWORD_KEY.enabled", ByPasswordConfigurationProperties::enabled)
            }
        }

        val byPasswordMinLength = ctx.parse {
            byPasswordProperties?.let {
                parser.getIntOrThrow(it, "$BY_PASSWORD_KEY.min-length", ByPasswordConfigurationProperties::minLength)
            }
        }

        val byPasswordMaxLength = ctx.parse {
            byPasswordProperties?.let {
                parser.getInt(it, "$BY_PASSWORD_KEY.max-length", ByPasswordConfigurationProperties::maxLength)
            }
        }

        return ParsedAuthConfig(
            issuer = issuer,
            issuerUri = issuerUri,
            accessExpiration = accessExpiration,
            idExpiration = idExpiration,
            refreshEnabled = refreshEnabled,
            refreshExpiration = refreshExpiration,
            dpopRequired = dpopRequired,
            authorizationCodeExpiration = authorizationCodeExpiration,
            interactiveFlowExpiration = interactiveFlowExpiration,
            grantExpiration = grantExpiration,
            identifierClaims = identifierClaims,
            userMergingEnabled = userMergingEnabled,
            byPasswordEnabled = byPasswordEnabled,
            byPasswordMinLength = byPasswordMinLength,
            byPasswordMaxLength = byPasswordMaxLength
        )
    }
}
