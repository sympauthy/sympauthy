package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.oauth2.OAuth2ErrorCode
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeEntity
import jakarta.inject.Singleton
import java.time.Duration

/**
 * Handle the mapping from the [InteractiveFlowSessionTypeOAuth2AuthorizeEntity] to the [InteractiveFlowSessionTypeOAuth2Authorize]
 * business model.
 *
 * If the content of the entity is not valid (e.g. an inconsistent PKCE challenge), an internal
 * [BusinessException] "mapper.interactive_flow_session_type_oauth2_authorize.invalid_property" is thrown.
 */
@Singleton
class InteractiveFlowSessionTypeOAuth2AuthorizeMapper {

    fun toInteractiveFlowSessionTypeOAuth2Authorize(
        entity: InteractiveFlowSessionTypeOAuth2AuthorizeEntity
    ): InteractiveFlowSessionTypeOAuth2Authorize {
        val (codeChallenge, codeChallengeMethod) = mapCodeChallenge(entity)
        return InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = entity.sessionId,
            clientId = entity.clientId ?: throw invalidBusinessException("clientId"),
            redirectUri = entity.redirectUri ?: throw invalidBusinessException("redirectUri"),
            requestedScopes = entity.requestedScopes.toList(),
            requestedClaims = RequestedClaims.of(
                idTokenClaimIds = entity.requestedIdTokenClaims,
                userInfoClaimIds = entity.requestedUserinfoClaims
            ),
            state = entity.state,
            nonce = entity.nonce,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            invitationId = entity.invitationId,
            requestError = requestError(entity.requestError),
            consentPrompted = entity.consentPrompted,
            maxAge = entity.maxAge?.let(Duration::ofSeconds),
            loginPrompted = entity.loginPrompted,
            selectAccountPrompted = entity.selectAccountPrompted,
            authenticationDate = entity.authenticationDate,
            credentialProvenDate = entity.credentialProvenDate,
            passwordId = entity.passwordId,
            passkeyId = entity.passkeyId,
            consentedScopes = entity.consentedScopes?.toList(),
            consentedAt = entity.consentedAt,
            consentedBy = consentedBy(entity.consentedBy),
            grantedScopes = entity.grantedScopes?.toList(),
            grantedAt = entity.grantedAt,
            grantedBy = grantedBy(entity.grantedBy),
        )
    }

    /**
     * Map the PKCE fields from the entity, validating consistency:
     * - If `codeChallengeMethod` is present but cannot be decoded, throw.
     * - If only one of `codeChallenge` / `codeChallengeMethod` is present, throw.
     */
    private fun mapCodeChallenge(
        entity: InteractiveFlowSessionTypeOAuth2AuthorizeEntity
    ): Pair<String?, CodeChallengeMethod?> {
        val codeChallenge = entity.codeChallenge
        val rawMethod = entity.codeChallengeMethod

        if (codeChallenge == null && rawMethod == null) {
            return null to null
        }
        if (codeChallenge != null && rawMethod == null) {
            throw invalidBusinessException("codeChallengeMethod")
        }
        if (codeChallenge == null && rawMethod != null) {
            throw invalidBusinessException("codeChallenge")
        }

        val method = CodeChallengeMethod.fromValueOrNull(rawMethod)
            ?: throw invalidBusinessException("codeChallengeMethod")

        return codeChallenge to method
    }

    /**
     * How the consentable scopes [consentedBy] names were consented, or null where none were.
     */
    private fun consentedBy(consentedBy: String?): ConsentedBy? {
        return consentedBy?.let {
            try {
                ConsentedBy.valueOf(it)
            } catch (e: IllegalArgumentException) {
                throw invalidBusinessException("consentedBy", e)
            }
        }
    }

    /**
     * The error the `error` token [requestError] names, or null where the request was accepted.
     */
    private fun requestError(requestError: String?): OAuth2ErrorCode? {
        return requestError?.let { token ->
            OAuth2ErrorCode.entries.firstOrNull { it.errorCode == token }
                ?: throw invalidBusinessException("requestError")
        }
    }

    /**
     * How the grantable scopes [grantedBy] names were granted, or null where none were.
     */
    private fun grantedBy(grantedBy: String?): GrantedBy? {
        return grantedBy?.let {
            try {
                GrantedBy.valueOf(it)
            } catch (e: IllegalArgumentException) {
                throw invalidBusinessException("grantedBy", e)
            }
        }
    }

    private fun invalidBusinessException(
        invalidProperty: String,
        cause: Throwable? = null
    ): BusinessException {
        return internalBusinessExceptionOf(
            detailsId = "mapper.interactive_flow_session_type_oauth2_authorize.invalid_property",
            throwable = cause,
            values = arrayOf("property" to invalidProperty)
        )
    }
}
