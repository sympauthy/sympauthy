package com.sympauthy.config.flow

import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.flow.AuthorizationFlow.Companion.DEFAULT_WEB_AUTHORIZATION_FLOW_ENDPOINT
import com.sympauthy.business.flow.AuthorizationFlow.Companion.DEFAULT_WEB_AUTHORIZATION_FLOW_ID
import com.sympauthy.business.flow.AuthorizationFlowType
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.ResetPasswordPages
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.flow.AuthorizationFlowConfigurationProperties.Companion.AUTHORIZATION_FLOWS_KEY
import com.sympauthy.config.mfa.MfaPasskeyConfigurationProperties.Companion.MFA_PASSKEY_KEY
import com.sympauthy.platform.mergeUri
import io.micronaut.http.uri.UriBuilder
import jakarta.inject.Singleton
import java.net.URI

@Singleton
class AuthorizationFlowsConfigValidator {

    /**
     * Build the flows the deployment configured. [rootUri] is the deployment's root URL, which a flow
     * declaring no root of its own falls back to. A flow must offer the TOTP pages when [totpMfaEnabled], and the
     * passkey pages, on the domain passkeys are created for, when [passkeyRpId] names one.
     */
    fun validate(
        ctx: ConfigParsingContext,
        parsed: List<ParsedAuthorizationFlow>,
        rootUri: URI,
        totpMfaEnabled: Boolean,
        passkeyRpId: String?
    ): List<AuthorizationFlow> {
        return parsed.mapNotNull { flow ->
            when (flow.type) {
                AuthorizationFlowType.WEB -> validateWebFlow(ctx, flow, rootUri, totpMfaEnabled, passkeyRpId)
                null -> null // Parse error, already reported.
            }
        }
    }

    /**
     * Refuse every page of [flow] a passkey is used from that is not on the domain [rpId] or under it: the sign-in
     * page, where a passkey signs in, and the pages enrolling one and answering a challenge with one. A browser refuses
     * a passkey ceremony from any other page, so a person sent there could never use one.
     */
    fun validatePasskeyDomain(ctx: ConfigParsingContext, flow: InteractiveFlow, rpId: String) {
        mapOf(
            "sign-in" to flow.signInUri,
            "mfa-passkey-enroll" to flow.mfaPasskeyEnrollUri,
            "mfa-passkey-challenge" to flow.mfaPasskeyChallengeUri
        ).forEach { (page, uri) ->
            val host = uri?.host?.lowercase() ?: return@forEach
            if (host != rpId && !host.endsWith(".$rpId")) {
                ctx.addError(
                    configExceptionOf(
                        "$MFA_PASSKEY_KEY.rp-id", "config.mfa.passkey.rp_id.flow_outside",
                        "flow" to flow.id,
                        "page" to page,
                        "host" to host,
                        "rpId" to rpId
                    )
                )
            }
        }
    }

    /**
     * Build the interactive flow bundled with this authorization server, whose pages it serves itself
     * under [rootUri].
     */
    fun bundledFlow(rootUri: URI): InteractiveFlow {
        val flowUri = UriBuilder.of(rootUri).path(DEFAULT_WEB_AUTHORIZATION_FLOW_ENDPOINT).build()
        return InteractiveFlow(
            id = DEFAULT_WEB_AUTHORIZATION_FLOW_ID,
            signInUri = UriBuilder.of(flowUri).path("sign-in").build(),
            signUpUri = UriBuilder.of(flowUri).path("sign-up").build(),
            mfaSelectionForEnrollmentUri = UriBuilder.of(flowUri).path("mfa/enrollment").build(),
            mfaSelectionForChallengeUri = UriBuilder.of(flowUri).path("mfa/challenge").build(),
            mfaTotpChallengeUri = UriBuilder.of(flowUri).path("mfa/totp").build(),
            mfaTotpEnrollUri = UriBuilder.of(flowUri).path("mfa/totp/enroll").build(),
            mfaPasskeyChallengeUri = UriBuilder.of(flowUri).path("mfa/passkey").build(),
            mfaPasskeyEnrollUri = UriBuilder.of(flowUri).path("mfa/passkey/enroll").build(),
            collectClaimsUri = UriBuilder.of(flowUri).path("claims/edit").build(),
            validateClaimsUri = UriBuilder.of(flowUri).path("claims/validate").build(),
            errorUri = UriBuilder.of(flowUri).path("error").build(),
            confirmUri = UriBuilder.of(flowUri).path("confirm").build(),
            consentUri = UriBuilder.of(flowUri).path("consent").build(),
            resetPassword = ResetPasswordPages(
                resetPasswordUri = UriBuilder.of(flowUri).path("reset-password").build(),
                validateUri = UriBuilder.of(flowUri).path("reset-password/validate").build(),
                chooseUri = UriBuilder.of(flowUri).path("reset-password/choose").build()
            ),
        )
    }

    private fun validateWebFlow(
        ctx: ConfigParsingContext,
        parsed: ParsedAuthorizationFlow,
        rootUri: URI,
        totpMfaEnabled: Boolean,
        passkeyRpId: String?
    ): InteractiveFlow? {
        val subCtx = ctx.child()
        val configKeyPrefix = "$AUTHORIZATION_FLOWS_KEY.${parsed.id}"

        // Resolve root URI: flow-specific root or fall back to the deployment's own.
        val flowRootUri = parsed.rootUri ?: rootUri

        val signInUri = resolveUri(flowRootUri, parsed.signInUri)
        val signUpUri = parsed.signUpUri?.let { resolveUri(flowRootUri, it) }
        val confirmUri = parsed.confirmUri?.let { resolveUri(flowRootUri, it) }
        val consentUri = parsed.consentUri?.let { resolveUri(flowRootUri, it) }
        val collectClaimsUri = resolveUri(flowRootUri, parsed.collectClaimsUri)
        val validateClaimsUri = resolveUri(flowRootUri, parsed.validateClaimsUri)
        val errorUri = resolveUri(flowRootUri, parsed.errorUri)
        val mfaSelectionForEnrollmentUri = parsed.mfaSelectionForEnrollmentUri?.let { resolveUri(flowRootUri, it) }
        val mfaSelectionForChallengeUri = parsed.mfaSelectionForChallengeUri?.let { resolveUri(flowRootUri, it) }
        val mfaTotpEnrollUri = parsed.mfaTotpEnrollUri?.let { resolveUri(flowRootUri, it) }
        val mfaTotpChallengeUri = parsed.mfaTotpChallengeUri?.let { resolveUri(flowRootUri, it) }
        val mfaPasskeyEnrollUri = parsed.mfaPasskeyEnrollUri?.let { resolveUri(flowRootUri, it) }
        val mfaPasskeyChallengeUri = parsed.mfaPasskeyChallengeUri?.let { resolveUri(flowRootUri, it) }
        val passkeyEnabled = passkeyRpId != null
        val mfaEnabled = totpMfaEnabled || passkeyEnabled

        // MFA cross-reference validation: both selection pages are needed whenever a second factor is enabled, since
        // a sign-up can lead to enrollment (even when optional) and a sign-in of an enrolled user to a challenge.
        if (mfaEnabled && mfaSelectionForEnrollmentUri == null) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.mfa-selection-for-enrollment",
                    "config.flow.mfa.selection_for_enrollment.missing"
                )
            )
        }
        if (mfaEnabled && mfaSelectionForChallengeUri == null) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.mfa-selection-for-challenge",
                    "config.flow.mfa.selection_for_challenge.missing"
                )
            )
        }
        if (totpMfaEnabled && mfaTotpEnrollUri == null) {
            subCtx.addError(
                configExceptionOf("$configKeyPrefix.mfa-totp-enroll", "config.flow.mfa.totp.enroll.missing")
            )
        }
        if (totpMfaEnabled && mfaTotpChallengeUri == null) {
            subCtx.addError(
                configExceptionOf("$configKeyPrefix.mfa-totp-challenge", "config.flow.mfa.totp.challenge.missing")
            )
        }
        if (passkeyEnabled && mfaPasskeyEnrollUri == null) {
            subCtx.addError(
                configExceptionOf("$configKeyPrefix.mfa-passkey-enroll", "config.flow.mfa.passkey.enroll.missing")
            )
        }
        if (passkeyEnabled && mfaPasskeyChallengeUri == null) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.mfa-passkey-challenge",
                    "config.flow.mfa.passkey.challenge.missing"
                )
            )
        }

        val resetPassword = validateResetPasswordPages(subCtx, parsed, flowRootUri)

        ctx.merge(subCtx)
        if (subCtx.hasErrors || signInUri == null || collectClaimsUri == null ||
            validateClaimsUri == null || errorUri == null
        ) {
            return null
        }

        val flow = InteractiveFlow(
            id = parsed.id,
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
            resetPassword = resetPassword
        )
        passkeyRpId?.let { validatePasskeyDomain(ctx, flow, it) }
        return flow
    }

    /**
     * Build the reset pages [parsed] names, or null where it names none of them. A flow naming some of them and
     * not all is refused, naming the keys it is missing: its sign-in page would offer a reset leading to a page
     * the flow does not have.
     */
    private fun validateResetPasswordPages(
        ctx: ConfigParsingContext,
        parsed: ParsedAuthorizationFlow,
        flowRootUri: URI
    ): ResetPasswordPages? {
        val configKeyPrefix = "$AUTHORIZATION_FLOWS_KEY.${parsed.id}"
        val pages = mapOf(
            "$configKeyPrefix.reset-password" to resolveUri(flowRootUri, parsed.resetPasswordUri),
            "$configKeyPrefix.reset-password-validate" to resolveUri(flowRootUri, parsed.resetPasswordValidateUri),
            "$configKeyPrefix.reset-password-choose" to resolveUri(flowRootUri, parsed.resetPasswordChooseUri)
        )
        val (namedKeys, missingKeys) = pages.keys.partition { pages[it] != null }
        if (namedKeys.isEmpty()) return null
        if (missingKeys.isNotEmpty()) {
            missingKeys.forEach { key ->
                ctx.addError(
                    configExceptionOf(
                        key, "config.flow.reset_password.missing",
                        "namedKeys" to namedKeys.joinToString()
                    )
                )
            }
            return null
        }
        val (resetPasswordUri, validateUri, chooseUri) = pages.values.map { it!! }
        return ResetPasswordPages(
            resetPasswordUri = resetPasswordUri,
            validateUri = validateUri,
            chooseUri = chooseUri
        )
    }

    private fun resolveUri(rootUri: URI?, uri: URI?): URI? {
        if (uri == null) return null
        return rootUri?.let { mergeUri(it, uri) } ?: uri
    }
}
