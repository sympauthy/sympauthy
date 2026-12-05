package com.sympauthy.business.flow.model

import com.sympauthy.business.flow.step.confirm.model.InteractiveFlowSessionConfirm
import com.sympauthy.business.flow.step.linkprovider.model.InteractiveFlowSessionLinkProvider
import com.sympauthy.business.flow.step.passwordreset.model.InteractiveFlowSessionPasswordReset
import com.sympauthy.business.flow.step.reauthentication.model.InteractiveFlowSessionReauthentication

/**
 * A step an [InteractiveFlowSession] serves: what the end-user goes through on the way through the
 * [InteractiveFlowType] the session runs.
 *
 * A session carries an ordered list of steps; each value selects the handler that owns that step's step
 * state machine and the writes it makes on completion, where it makes any. Which role a step plays in a session —
 * a gate in front of another, a follow-up right after another — is `docs/design/interactive-flow.md`.
 */
enum class InteractiveFlowStep {
    /**
     * A gate the signed-in end-user must clear before the rest of the session runs: they must explicitly
     * approve an action a client (or an administrator) initiated on their behalf. Put first in the session of a
     * flow started on their behalf (e.g. [InteractiveFlowType.MFA_ENROLLMENT]) so it is driven first. What is being
     * confirmed is described by the session's attached confirm record ([InteractiveFlowSessionConfirm]).
     */
    CONFIRM,

    /**
     * The end-user must sign in, on the sign-in step. Settled once the session holds an account, however it came
     * to hold it: a password signed in or signed up with, a provider's callback that found an account or created
     * one, a password reset's code, a re-authentication's proof.
     *
     * Its follow-up is the second factor the account it settled calls for ([MFA_CHALLENGE] or [MFA_ENROLLMENT]),
     * inserted right after it.
     */
    SIGN_IN,

    /**
     * The end-user must sign up, on the sign-up step — or on the sign-in step where the flow configures no sign-up
     * page. Settled as [SIGN_IN] is, once the session holds an account, so an end-user signing in to an existing
     * account settles it too.
     *
     * Its follow-up is the second factor the account it settled calls for, as [SIGN_IN]'s is.
     */
    SIGN_UP,

    /**
     * The end-user must give the claims the audience of the client still lacks, on the claims step, and validate
     * the ones to validate, on the claim validation step. Settled once every identifier claim and every claim the
     * audience requires within the scopes consented holds a value, every claim the invitation proposes is
     * answered, and every claim to validate is validated.
     *
     * It acts on nothing while the session's account still has to pass its second factor, since the claims step
     * shows the values the account holds.
     */
    CLAIMS,

    /**
     * The end-user must enroll a multi-factor authentication method (TOTP). Inserted right after [SIGN_IN] or
     * [SIGN_UP] where the account signed up in this session or the deployment requires one, or run by an
     * [InteractiveFlowType.MFA_ENROLLMENT] flow.
     */
    MFA_ENROLLMENT,

    /**
     * The end-user must pass a multi-factor authentication challenge (TOTP) with an already-enrolled method.
     * Inserted right after the step that established an enrolled account ([SIGN_IN], [SIGN_UP] or
     * [REAUTHENTICATION]).
     */
    MFA_CHALLENGE,

    /**
     * A gate that makes the end-user prove they control the account its re-authentication record
     * ([InteractiveFlowSessionReauthentication]) names, before a sensitive step proceeds.
     *
     * It reuses the sign-in step ([InteractiveFlowStepPage.SignIn]) but with **prove, never establish another**
     * semantics: the authenticated credential must resolve to the named account (fail on mismatch). Where the
     * session already has that account as its [OnGoingInteractiveFlowSession.userId], it is left as it is; where
     * the session has no user yet, proving the account is what signs it in, and nothing else can. Only the
     * credentials the account already has are offered (password if set, providers already linked to it). When the
     * account is MFA-enrolled, a fresh [MFA_CHALLENGE] is inserted right after it so re-authentication is at least as
     * strong as the account's own login.
     *
     * Put in front of the sensitive step it guards, on a session that may or may not have a user yet.
     */
    REAUTHENTICATION,

    /**
     * Link a third-party identity provider to the end-user's account, fixed as the session's
     * [OnGoingInteractiveFlowSession.userId] by the time this step runs. The end-user authorizes with the
     * target provider — its id, and the only subject it may link where there is one, are stored on the session's
     * attached link record ([InteractiveFlowSessionLinkProvider]) — and on the provider callback the resolved
     * subject is linked to that user, subject to hard-fail conflict checks (the subject, or an identifier claim,
     * already owned by another account).
     *
     * Always gated by a [REAUTHENTICATION] step: linking a provider mints a durable login credential, so the
     * browser must prove it genuinely owns the account before the link commits. It is run by an
     * [InteractiveFlowType.LINK_PROVIDER] flow, driven behind a [CONFIRM] gate, or stands as a gate in front of the
     * steps of another flow. Where its record binds a subject, only that identity is linked.
     */
    LINK_PROVIDER,

    /**
     * A gate the end-user adds from the sign-in step, in front of the step that step is serving ([SIGN_IN], or
     * [SIGN_UP] where the sign-in step serves an invitation's sign-up), to reset a password they forgot rather
     * than sign in with it. Put there when the end-user asks for it, which is a choice of theirs rather than
     * something the session or the configuration implies.
     *
     * The end-user types an identifier, then the code sent to the proven email address of the account holding
     * it, then a new password. The code establishes [OnGoingInteractiveFlowSession.userId] as a password sign-in
     * does, so the flow then continues as after one, a second factor included. The new password replaces the
     * account's others, and the grants they opened are revoked, only once the session completes. A session
     * whose user is established otherwise, by a sign-in before any code was proven, leaves it resolved with
     * nothing to apply.
     *
     * Its progress is the session's attached password reset record ([InteractiveFlowSessionPasswordReset]).
     */
    PASSWORD_RESET
}
