package com.sympauthy.business.flow.step.reauthentication

import com.sympauthy.business.audit.AuditAuthFactor
import com.sympauthy.business.audit.AuditAuthProtocol
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepHandler
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.InteractiveFlowWalkContext
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.PreparedTerminalEffect
import com.sympauthy.business.flow.PreparedUndo
import com.sympauthy.business.flow.establishingStepOrNull
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.secondFactorProven
import com.sympauthy.business.flow.step.linkprovider.LinkProviderInteractiveFlowStepManager
import com.sympauthy.business.user.UserManager
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * [InteractiveFlowStepHandler] for the [InteractiveFlowStep.REAUTHENTICATION] gate: it makes the end-user
 * prove they control the account its re-authentication record names, before a sensitive step proceeds.
 *
 * It shares the sign-in page ([InteractiveFlowStepPage.SignIn]), naming the account to prove on it. A credential
 * verified there is applied with **prove, never establish another** semantics by
 * [ReauthenticationCredentialApplier], which records the proof on the session's re-authentication record and so
 * signs the account in where the session has no user yet. This handler reads that record to decide whether the
 * sign-in step is still needed, and once the flow completes, to move the person's last authentication to the
 * moment it holds.
 *
 * When the account is MFA-enrolled, a fresh [InteractiveFlowStep.MFA_CHALLENGE] is inserted as a follow-up
 * (like [com.sympauthy.business.flow.step.signin.SignInInteractiveFlowStepHandler] does) so
 * re-authentication is at least as strong as the account's own login — unless a passkey proved the account, which
 * passes the second factor too.
 */
@Singleton
class ReauthenticationInteractiveFlowStepHandler(
    @Inject private val reauthenticationManager: ReauthenticationInteractiveFlowStepManager,
    @Inject private val linkProviderManager: LinkProviderInteractiveFlowStepManager,
    @Inject private val mfaManager: InteractiveFlowSessionMfaManager,
    @Inject private val userManager: UserManager,
    @Inject private val auditManager: AuditManager,
) : InteractiveFlowStepHandler {

    override val step = InteractiveFlowStep.REAUTHENTICATION

    /**
     * The sign-in page, as the account the gate names, until a credential proves it. Nothing lets the end-user
     * leave it to sign up or reset a password: either would give the session an account other than the one named.
     */
    override suspend fun nextPageOrNull(
        session: OnGoingInteractiveFlowSession,
        walkContext: InteractiveFlowWalkContext
    ): InteractiveFlowStepPage? {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        if (reauthentication?.primaryCredentialProven == true) return null
        return InteractiveFlowStepPage.SignIn(
            userId = reauthentication?.userId,
            signUpAllowed = false,
            passwordResetAllowed = false
        )
    }

    /**
     * The proof is taken back, with the second factor that followed it, as
     * [ReauthenticationInteractiveFlowStepManager.markPrimaryCredentialUnproven] does.
     */
    override suspend fun prepareUndo(session: OnGoingInteractiveFlowSession): PreparedUndo {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        if (reauthentication?.primaryCredentialProven != true) return PreparedUndo.Pass
        return PreparedUndo.Apply { undone ->
            reauthenticationManager.markPrimaryCredentialUnproven(mfaManager.withdrawSecondFactor(undone))
        }
    }

    /**
     * Where the gate stands in front of a sign-in, a provider sign-in that met an existing account put it there, and
     * going back from it takes it out with the provider link behind it: the end-user is back on the sign-in, and
     * may sign in another way. Null where the session was started for the account the gate names.
     */
    override suspend fun prepareWithdrawal(session: OnGoingInteractiveFlowSession): PreparedUndo.Apply? {
        if (session.establishingStepOrNull == null) return null
        return PreparedUndo.Apply(linkProviderManager::withdrawLinkProviderGates)
    }

    /**
     * Which account the gate asks the end-user to prove, and the moment its primary credential was proven. The
     * second factor this gate inserts is a step of its own and describes itself.
     */
    override suspend fun debugInformation(session: InteractiveFlowSession): List<DebugInformation> {
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        return listOf(
            DebugInformation.Text("user_id", reauthentication?.userId?.toString()),
            DebugInformation.Date(
                "primary_credential_proven_at",
                reauthentication?.primaryCredentialProvenDate
            )
        )
    }

    /**
     * Once the primary credential is proven, a fresh challenge of the second factor the account has, as
     * [InteractiveFlowSessionMfaManager.getChallengeFollowUpSteps] answers it.
     */
    override suspend fun followUpSteps(session: OnGoingInteractiveFlowSession): List<InteractiveFlowStep> {
        return mfaManager.getChallengeFollowUpSteps(session)
    }

    /**
     * Move the person's last authentication to the moment the gate saw their credential: they proved one, and
     * the flow it guarded is completing, even though that flow opens no grant.
     *
     * Where that flow is no authorization, the sign-in is recorded here as a Logon opening no session, with no
     * authorization behind it; an authorization records its own Logon, beside the grant it opens.
     */
    override suspend fun prepareTerminalEffect(session: OnGoingInteractiveFlowSession): PreparedTerminalEffect {
        val userId = session.userId ?: return PreparedTerminalEffect.None
        val reauthentication = reauthenticationManager.fetchReauthenticationOrNull(session)
        val provenDate = reauthentication?.primaryCredentialProvenDate ?: return PreparedTerminalEffect.None
        return PreparedTerminalEffect.Apply {
            userManager.markAuthenticated(userId, provenDate)
            if (session.flowType != InteractiveFlowType.OAUTH2_AUTHORIZE) {
                auditManager.recordLogon(
                    sessionId = session.id,
                    userId = userId,
                    clientId = session.initiatingClientId,
                    grant = null,
                    authProtocol = AuditAuthProtocol.UNKNOWN,
                    isMfa = session.secondFactorProven,
                    authFactor = AuditAuthFactor.WEBAUTHN.takeIf {
                        reauthentication.passkeyId != null || InteractiveFlowStep.PASSKEY_CHALLENGE in session.steps
                    }
                )
            }
        }
    }
}
