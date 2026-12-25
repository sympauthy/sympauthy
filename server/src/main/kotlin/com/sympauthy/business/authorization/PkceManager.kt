package com.sympauthy.business.authorization

import com.sympauthy.business.exception.businessExceptionOf
import jakarta.inject.Singleton

/**
 * Handles PKCE (Proof Key for Code Exchange, RFC 7636) verification during token exchange.
 */
@Singleton
class PkceManager {

    /**
     * Verify that [codeVerifier] is the one [codeChallenge] was derived from with [codeChallengeMethod], as
     * RFC 7636 §4.6 has it. Every authorization code carries a challenge, so a request without a verifier is
     * refused.
     *
     * Throws `token.pkce.missing_code_verifier` where [codeVerifier] is null or blank, and
     * `token.pkce.invalid_code_verifier` where it does not derive [codeChallenge].
     */
    fun verifyCodeVerifier(
        codeVerifier: String?,
        codeChallenge: String,
        codeChallengeMethod: CodeChallengeMethod
    ) {
        if (codeVerifier.isNullOrBlank()) {
            throw businessExceptionOf(
                detailsId = "token.pkce.missing_code_verifier"
            )
        }

        if (codeChallengeMethod.challengeOf(codeVerifier) != codeChallenge) {
            throw businessExceptionOf(
                detailsId = "token.pkce.invalid_code_verifier"
            )
        }
    }
}
