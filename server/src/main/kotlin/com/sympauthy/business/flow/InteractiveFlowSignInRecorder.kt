package com.sympauthy.business.flow

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditAuthProtocol
import com.sympauthy.business.audit.AuditFailure
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.flow.type.oauth2authorize.OAuth2AuthorizeInteractiveFlowTypeManager
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Records a sign-in a step of the flow refused against an account, as `docs/design/audit.md` has a failed Logon: to
 * the client the session's authorization is for, or to the one that started it, and under the protocol that
 * authorization asked for.
 */
@Singleton
class InteractiveFlowSignInRecorder(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val auditManager: AuditManager
) {

    /**
     * Record that [session] failed to sign into the account [userId], for [failure]. [typedIdentifier] is the
     * identifier as typed, on a sign-in by identifier and password, and [authFactor] the passkey refused, where one
     * was.
     */
    suspend fun recordFailedSignIn(
        session: InteractiveFlowSession,
        userId: UUID,
        failure: AuditFailure,
        typedIdentifier: String? = null,
        authFactor: AuditAuthFactor? = null
    ) {
        val oauth2 = if (session.flowType == InteractiveFlowType.OAUTH2_AUTHORIZE) {
            authorizationManager.fetchOAuth2OrNull(session)
        } else {
            null
        }
        val authProtocol = when {
            oauth2 == null -> AuditAuthProtocol.UNKNOWN
            BuiltInGrantableScopeId.OPENID in oauth2.requestedScopes -> AuditAuthProtocol.OPENID
            else -> AuditAuthProtocol.OAUTH2
        }
        auditManager.recordFailedLogon(
            userId = userId,
            failure = failure,
            clientId = oauth2?.clientId ?: session.initiatingClientId,
            authProtocol = authProtocol,
            typedIdentifier = typedIdentifier,
            authFactor = authFactor
        )
    }
}
