package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditAuthProtocol
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.authorization.AuthorizationCodeManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.client.Client
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.InteractiveFlowTypeHandler
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.mfa.secondFactorProven
import com.sympauthy.business.flow.step.consent.ConsentInteractiveFlowStepManager
import com.sympauthy.business.grant.GrantManager
import com.sympauthy.business.invitation.InvitationManager
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.password.PasswordManager
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.granting.UserGrantScopesResult
import com.sympauthy.business.scope.granting.UserScopeGrantingManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.features.FeaturesConfig
import com.sympauthy.config.features.orThrow
import com.sympauthy.platform.wireName
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.UUID

/**
 * [InteractiveFlowTypeHandler] for the OAuth2 / OpenID Connect authorization a client asked for at
 * `/api/oauth2/authorize`.
 *
 * Owns what completing the authorization does for the client — grant the requested scopes, record the consent
 * and issue the authorization code, or fail when no scope can be granted and the client may not be accessed without
 * one — and that the code is handed out once. What the end-user goes through for it is the session's steps'.
 */
@Singleton
class OAuth2AuthorizeInteractiveFlowTypeHandler(
    @Inject private val authorizationManager: OAuth2AuthorizeInteractiveFlowTypeManager,
    @Inject private val collectedClaimManager: CollectedClaimManager,
    @Inject private val scopeGrantingManager: UserScopeGrantingManager,
    @Inject private val consentManager: ConsentManager,
    @Inject private val consentStepManager: ConsentInteractiveFlowStepManager,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val authorizationCodeManager: AuthorizationCodeManager,
    @Inject private val grantManager: GrantManager,
    @Inject private val userManager: UserManager,
    @Inject private val passwordManager: PasswordManager,
    @Inject private val passkeyManager: PasskeyManager,
    @Inject private val uncheckedFeaturesConfig: FeaturesConfig,
    @Inject private val auditManager: AuditManager,
) : InteractiveFlowTypeHandler {

    override val flowType = InteractiveFlowType.OAUTH2_AUTHORIZE

    /**
     * The hand-off carries the authorization code, which goes to the request that completed the session and
     * to no other. Answering a later one with it would give the code to whoever holds the state, which
     * outlives the flow and travels in URLs, and send the client a code it may have already exchanged.
     */
    override val handsOffOnce = true

    /**
     * The client's request as it stands, the consent and grant decisions taken on it, and whether each of the
     * three values that must not be published is there.
     *
     * `state` and `nonce` are reported as present or absent because they exist so that only the client and the
     * browser hold them. `code_challenge` is neither — it travelled in the authorize request and the verifier
     * is never stored here — and is reported beside its method because a 43-character string tells an operator
     * nothing they can act on. The authorization code is never read here.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val oauth2 = authorizationManager.fetchReadableOAuth2OrNull(session)
        return listOf(
            DebugInformation.Text("client_id", oauth2?.clientId),
            DebugInformation.Text("redirect_uri", oauth2?.redirectUri),
            DebugInformation.TextList("requested_scopes", oauth2?.requestedScopes),
            DebugInformation.TextList("consented_scopes", oauth2?.consentedScopes),
            DebugInformation.Date("consented_at", oauth2?.consentedAt),
            DebugInformation.Text("consented_by", oauth2?.consentedBy?.wireName),
            DebugInformation.TextList("granted_scopes", oauth2?.grantedScopes),
            DebugInformation.Date("granted_at", oauth2?.grantedAt),
            DebugInformation.Text("granted_by", oauth2?.grantedBy?.wireName),
            DebugInformation.Text("invitation_id", oauth2?.invitationId?.toString()),
            DebugInformation.Presence("state", oauth2?.let { it.state != null }),
            DebugInformation.Presence("nonce", oauth2?.let { it.nonce != null }),
            DebugInformation.Presence("code_challenge", oauth2?.let { it.codeChallenge != null }),
            DebugInformation.Text("code_challenge_method", oauth2?.codeChallengeMethod?.value)
        )
    }

    /**
     * Grant the requested scopes for the ongoing [session], and return the writes recording the authorization.
     *
     * Returns [PreparedTerminalEffect.Fail] where the invitation the completion would consume is refused, as
     * [OAuth2AuthorizeInteractiveFlowTypeManager.getInvitationRefusalOrNull] answers it.
     *
     * If the allowAccessToClientWithoutScope flag is false and no scope has been granted, returns
     * [PreparedTerminalEffect.Fail] so the engine fails the session and the end-user is not allowed to continue
     * to the client.
     *
     * The scopes are decided here, before the completion transaction, and carried to the writes in memory, for
     * the reasons `docs/design/oauth2-authorization.md` and `docs/design/interactive-flow.md` give. The claims
     * handed to the granting pipeline are the ones this authorization's audience has, with no consent applied,
     * as `docs/design/claims.md` has every configured rule see them.
     */
    override suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect {
        val featuresConfig = uncheckedFeaturesConfig.orThrow()

        val userId = session.userId
            ?: throw internalBusinessExceptionOf("flow.authorization_flow.complete.missing_user")
        // The client is resolved once here and threaded downward: the granting pipeline answers for it, the
        // consent recorded after it is the one it acts under, and neither resolves it again.
        val oauth2 = authorizationManager.fetchOAuth2(session)
        val client = authorizationManager.getClient(oauth2)
        authorizationManager.getInvitationRefusalOrNull(session, oauth2)?.let { return PreparedTerminalEffect.Fail(it) }
        val audienceClaims = collectedClaimManager.findByUserIdAndAudience(userId, client.audience.id)

        // Grant only grantable scopes through the granting pipeline
        val grantScopesResult = scopeGrantingManager.grantScopes(
            session = session,
            oauth2 = oauth2,
            client = client,
            audienceClaims = audienceClaims
        )

        val hasAnyScope = grantScopesResult.grantedScopes.isNotEmpty() ||
                !oauth2.consentedScopes.isNullOrEmpty()
        if (!hasAnyScope && !featuresConfig.allowAccessToClientWithoutScope) {
            // No scope has been granted and the end-user is not allowed to continue to the client in this state.
            return PreparedTerminalEffect.Fail(
                businessExceptionOf(
                    detailsId = "flow.authorization_flow.complete.no_scope",
                    descriptionId = "description.flow.unauthorized_to_access_client",
                )
            )
        }
        return PreparedTerminalEffect.Apply {
            recordAuthorization(session, userId, client, grantScopesResult)
        }
    }

    /**
     * Record the authorization [grantScopesResult] decided for the ongoing [session] of [userId], for its [client]:
     * the granted scopes, the consent, the consumed invitation, the grant, the authorization code and the person's
     * last authentication.
     *
     * Every row it writes attaches to the account, so it requires the account promoted, in the transaction
     * that commits the promotion.
     *
     * The consent [client] acts under is saved with the consentable scopes the authorization asked for, and the ones
     * the end-user accepted on the consent page, merged into the active one as [ConsentManager.saveConsent] does. The
     * scopes are consented by the end-user where every one of them is one they gave on a consent page, this one or an
     * earlier one, and automatically otherwise — a grant opened under no consentable scope included.
     *
     * The grant every token of this authorization will be issued under is opened here, once the scopes and the
     * consent it rests on are decided, and the authorization code is generated after it, naming it.
     *
     * The invitation, if one brought the end-user here and it reaches the account, is consumed here too rather
     * than at sign-up, for the reason `docs/design/provisional-user.md` gives: of two sign-ups holding one
     * invitation, the first to complete takes it and the second is refused. A session that signed in to an
     * existing account leaves it pending, as [OAuth2AuthorizeInteractiveFlowTypeManager.canInvitationReachAccount]
     * answers.
     *
     * The person's last authentication moves last, to the moment their credential was proven, which is the
     * `auth_time` of the tokens the code leads to, and the sign-in is recorded as a Logon opening the grant.
     *
     * Throws the non-recoverable `flow.authorization_flow.complete.password_replaced` where the password the session
     * proved has been replaced since, by a reset in another session, and
     * `flow.authorization_flow.complete.passkey_removed` where the passkey it proved has been removed since. See
     * `docs/design/grants.md`.
     */
    private suspend fun recordAuthorization(
        session: OnGoingInteractiveFlowSession,
        userId: UUID,
        client: Client,
        grantScopesResult: UserGrantScopesResult
    ) {
        // The account was promoted, and the session completed, before any terminal effect is applied, so it is
        // read as a committed one.
        val user = userManager.findById(userId)
        val grantedOAuth2 = authorizationManager.setGrantedScopes(
            session = session,
            grantedScopes = grantScopesResult.grantedScopes,
            grantedBy = grantScopesResult.grantedBy
        )
        grantedOAuth2.passwordId?.let { checkPasswordStillStored(user, it) }
        grantedOAuth2.passkeyId?.let { checkPasskeyStillStored(user, it) }
        val consentableScopes = grantedOAuth2.consentedScopes.orEmpty()
        val consent = consentManager.saveConsent(
            user = user,
            client = client,
            scopes = consentableScopes,
            userConsentedScopes = consentStepManager.fetchConsentOrNull(session)?.scopes.orEmpty()
        )
        val consentedBy = if (
            consentableScopes.isNotEmpty() && consent.userConsentedScopes.containsAll(consentableScopes)
        ) {
            ConsentedBy.USER
        } else {
            ConsentedBy.AUTO
        }
        val oauth2 = authorizationManager.setConsentedBy(session, grantedOAuth2, consentedBy)
        val invitationId = oauth2.invitationId
        if (invitationId != null && authorizationManager.canInvitationReachAccount(session)) {
            invitationManager.consumeInvitation(invitationManager.findById(invitationId), user)
        }
        val grant = grantManager.createAuthorizationCodeGrant(session, oauth2, userId, client.audience.id, consent.id)
        authorizationCodeManager.generateCode(oauth2, grant)
        oauth2.credentialProvenDate?.let { userManager.markAuthenticated(userId, it) }
        auditManager.recordLogon(
            sessionId = session.id,
            userId = userId,
            clientId = oauth2.clientId,
            grant = grant,
            authProtocol = if (BuiltInGrantableScopeId.OPENID in oauth2.requestedScopes) {
                AuditAuthProtocol.OPENID
            } else {
                AuditAuthProtocol.OAUTH2
            },
            isMfa = session.secondFactorProven,
            authFactor = AuditAuthFactor.WEBAUTHN.takeIf {
                oauth2.passkeyId != null || InteractiveFlowStep.PASSKEY_CHALLENGE in session.steps
            }
        )
    }

    private suspend fun checkPasskeyStillStored(user: User, passkeyId: UUID) {
        if (!passkeyManager.isStored(user.id, passkeyId)) {
            throw businessExceptionOf(
                detailsId = "flow.authorization_flow.complete.passkey_removed",
                descriptionId = "description.flow.authorization_flow.complete.passkey_removed"
            )
        }
    }

    private suspend fun checkPasswordStillStored(user: User, passwordId: UUID) {
        if (!passwordManager.isPasswordStored(user, passwordId)) {
            throw businessExceptionOf(
                detailsId = "flow.authorization_flow.complete.password_replaced",
                descriptionId = "description.flow.authorization_flow.complete.password_replaced"
            )
        }
    }
}
