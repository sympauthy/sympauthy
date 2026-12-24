package com.sympauthy.config.flow

import com.sympauthy.business.flow.AuthorizationFlowType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.flow.AuthorizationFlowConfigurationProperties.Companion.AUTHORIZATION_FLOWS_KEY
import jakarta.inject.Singleton
import java.net.URI

data class ParsedAuthorizationFlow(
    val id: String,
    val type: AuthorizationFlowType?,
    val rootUri: URI?,
    val signInUri: URI?,
    val signUpUri: URI?,
    val confirmUri: URI?,
    val consentUri: URI?,
    val collectClaimsUri: URI?,
    val validateClaimsUri: URI?,
    val errorUri: URI?,
    val mfaSelectionForEnrollmentUri: URI?,
    val mfaSelectionForChallengeUri: URI?,
    val mfaTotpEnrollUri: URI?,
    val mfaTotpChallengeUri: URI?,
    val mfaPasskeyEnrollUri: URI?,
    val mfaPasskeyChallengeUri: URI?,
    val resetPasswordUri: URI?,
    val resetPasswordValidateUri: URI?,
    val resetPasswordChooseUri: URI?
)

@Singleton
class AuthorizationFlowsConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        propertiesList: List<AuthorizationFlowConfigurationProperties>
    ): List<ParsedAuthorizationFlow> {
        return propertiesList.map { properties ->
            parseFlow(ctx, properties)
        }
    }

    private fun parseFlow(
        ctx: ConfigParsingContext,
        properties: AuthorizationFlowConfigurationProperties
    ): ParsedAuthorizationFlow {
        val configKeyPrefix = "$AUTHORIZATION_FLOWS_KEY.${properties.id}"
        val type = ctx.parse {
            parser.getEnumOrThrow<AuthorizationFlowConfigurationProperties, AuthorizationFlowType>(
                properties, "$configKeyPrefix.type",
                AuthorizationFlowConfigurationProperties::type
            )
        }
        val rootUri = ctx.parse {
            parser.getUri(properties, "$configKeyPrefix.root", AuthorizationFlowConfigurationProperties::root)
        }
        val signInUri = ctx.parse {
            parser.getUriOrThrow(
                properties,
                "$configKeyPrefix.sign-in",
                AuthorizationFlowConfigurationProperties::signIn
            )
        }
        val signUpUri = properties.signUp?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.sign-up",
                    AuthorizationFlowConfigurationProperties::signUp
                )
            }
        }
        val confirmUri = properties.confirm?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.confirm",
                    AuthorizationFlowConfigurationProperties::confirm
                )
            }
        }
        val consentUri = properties.consent?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.consent",
                    AuthorizationFlowConfigurationProperties::consent
                )
            }
        }
        val collectClaimsUri = ctx.parse {
            parser.getUriOrThrow(
                properties, "$configKeyPrefix.collect-claims",
                AuthorizationFlowConfigurationProperties::collectClaims
            )
        }
        val validateClaimsUri = ctx.parse {
            parser.getUriOrThrow(
                properties, "$configKeyPrefix.validate-claims",
                AuthorizationFlowConfigurationProperties::validateClaims
            )
        }
        val errorUri = ctx.parse {
            parser.getUriOrThrow(properties, "$configKeyPrefix.error", AuthorizationFlowConfigurationProperties::error)
        }
        val mfaSelectionForEnrollmentUri = properties.mfaSelectionForEnrollment?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-selection-for-enrollment",
                    AuthorizationFlowConfigurationProperties::mfaSelectionForEnrollment
                )
            }
        }
        val mfaSelectionForChallengeUri = properties.mfaSelectionForChallenge?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-selection-for-challenge",
                    AuthorizationFlowConfigurationProperties::mfaSelectionForChallenge
                )
            }
        }
        val mfaTotpEnrollUri = properties.mfaTotpEnroll?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-totp-enroll",
                    AuthorizationFlowConfigurationProperties::mfaTotpEnroll
                )
            }
        }
        val mfaTotpChallengeUri = properties.mfaTotpChallenge?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-totp-challenge",
                    AuthorizationFlowConfigurationProperties::mfaTotpChallenge
                )
            }
        }
        val mfaPasskeyEnrollUri = properties.mfaPasskeyEnroll?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-passkey-enroll",
                    AuthorizationFlowConfigurationProperties::mfaPasskeyEnroll
                )
            }
        }
        val mfaPasskeyChallengeUri = properties.mfaPasskeyChallenge?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.mfa-passkey-challenge",
                    AuthorizationFlowConfigurationProperties::mfaPasskeyChallenge
                )
            }
        }
        val resetPasswordUri = properties.resetPassword?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.reset-password",
                    AuthorizationFlowConfigurationProperties::resetPassword
                )
            }
        }
        val resetPasswordValidateUri = properties.resetPasswordValidate?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.reset-password-validate",
                    AuthorizationFlowConfigurationProperties::resetPasswordValidate
                )
            }
        }
        val resetPasswordChooseUri = properties.resetPasswordChoose?.let {
            ctx.parse {
                parser.getUriOrThrow(
                    properties, "$configKeyPrefix.reset-password-choose",
                    AuthorizationFlowConfigurationProperties::resetPasswordChoose
                )
            }
        }
        return ParsedAuthorizationFlow(
            id = properties.id,
            type = type,
            rootUri = rootUri,
            signInUri = signInUri,
            signUpUri = signUpUri,
            confirmUri = confirmUri,
            consentUri = consentUri,
            collectClaimsUri = collectClaimsUri,
            validateClaimsUri = validateClaimsUri,
            errorUri = errorUri,
            mfaSelectionForEnrollmentUri = mfaSelectionForEnrollmentUri,
            mfaSelectionForChallengeUri = mfaSelectionForChallengeUri,
            mfaTotpEnrollUri = mfaTotpEnrollUri,
            mfaTotpChallengeUri = mfaTotpChallengeUri,
            mfaPasskeyEnrollUri = mfaPasskeyEnrollUri,
            mfaPasskeyChallengeUri = mfaPasskeyChallengeUri,
            resetPasswordUri = resetPasswordUri,
            resetPasswordValidateUri = resetPasswordValidateUri,
            resetPasswordChooseUri = resetPasswordChooseUri
        )
    }
}
