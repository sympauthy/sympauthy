package com.sympauthy.business.flow.model

/**
 * A purpose an [InteractiveFlowSession] serves.
 *
 * A session carries an ordered list of purposes; each value selects the handler that owns that purpose's step
 * state machine, and — for the session's initiating purpose — its terminal handoff.
 */
enum class InteractiveFlowPurpose {
    /**
     * A gate the signed-in end-user must clear before the rest of the session runs: they must explicitly
     * approve an action a client (or an administrator) initiated on their behalf. Prepended in front of the
     * initiating purpose (e.g. [MFA_ENROLLMENT]) so it is driven first; it owns no terminal handoff and is
     * never a session's [InteractiveFlowSession.initiatingPurpose]. What is being confirmed is described by
     * the session's attached confirm record ([InteractiveFlowSessionConfirm]).
     */
    CONFIRM,

    /**
     * The session backs the OAuth2 / OpenID Connect authorization flow initiated by a client at
     * `/api/oauth2/authorize`.
     */
    OAUTH2_AUTHORIZE,

    /**
     * The end-user must enroll a multi-factor authentication method (TOTP). Inserted right after another
     * purpose (e.g. [OAUTH2_AUTHORIZE]) that requires MFA and whose user is not yet enrolled, or run standalone
     * from a client-initiated enrollment.
     */
    MFA_ENROLLMENT,

    /**
     * The end-user must pass a multi-factor authentication challenge (TOTP) with an already-enrolled method.
     * Inserted right after another purpose (e.g. [OAUTH2_AUTHORIZE]) that requires MFA and whose user is
     * enrolled.
     */
    MFA_CHALLENGE,

    /**
     * A gate that makes the end-user prove they control the account its re-authentication record
     * ([InteractiveFlowSessionReauthentication]) names, before a sensitive step proceeds.
     *
     * It reuses the sign-in step ([InteractiveFlowStep.SignIn]) but with **prove, never establish another**
     * semantics: the authenticated credential must resolve to the named account (fail on mismatch). Where the
     * session already has that account as its [InteractiveFlowSession.userId], it is left as it is; where the
     * session has no user yet, proving the account is what signs it in, and nothing else can. Only the credentials
     * the account already has are offered (password if set, providers already linked to it). When the account is
     * MFA-enrolled, a fresh [MFA_CHALLENGE] is inserted right after it so re-authentication is at least as strong
     * as the account's own login.
     *
     * Prepended in front of a sensitive purpose by whatever adds it: a client- or admin-initiated provider link,
     * or a provider sign-in whose identity collided with an existing account, in front of [OAUTH2_AUTHORIZE].
     */
    REAUTHENTICATION,

    /**
     * Link a third-party identity provider to the end-user's account, fixed as the session's
     * [InteractiveFlowSession.userId] by the time this purpose runs. The end-user authorizes with the target
     * provider — its id, and the only subject it may link where there is one, are stored on the session's attached
     * link record ([InteractiveFlowSessionLinkProvider]) — and on the provider callback the resolved subject is
     * linked to that user, subject to hard-fail conflict checks (the subject, or an identifier claim, already owned
     * by another account).
     *
     * Always gated by a [REAUTHENTICATION] step: linking a provider mints a durable login credential, so the
     * browser must prove it genuinely owns the account before the link commits. It plays two roles:
     * - initiating, for a link a client or an administrator started, driven behind a [CONFIRM] gate.
     * - a gate in front of [OAUTH2_AUTHORIZE], put there with its [REAUTHENTICATION] when a provider sign-in
     *   asserts the identifier claims of an existing account and `auth.user-merging-enabled` is set. The link is
     *   then bound to the identity the end-user signed in with.
     */
    LINK_PROVIDER,

    /**
     * A gate the end-user adds in front of [OAUTH2_AUTHORIZE] from the sign-in step, to reset a password they
     * forgot rather than sign in with it. Prepended when the end-user asks for it, which is a choice of theirs
     * rather than something the session or the configuration implies.
     *
     * The end-user types an identifier, then the code sent to the proven email address of the account holding
     * it, then a new password. The code establishes [InteractiveFlowSession.userId] as a password sign-in does,
     * so the authorization then continues as after one, a second factor included. The new password replaces the
     * account's others, and the grants they opened are revoked, only once the session completes. A session
     * whose user is established otherwise, by a sign-in before any code was proven, leaves it resolved with
     * nothing to apply.
     *
     * Its progress is the session's attached password reset record ([InteractiveFlowSessionPasswordReset]); it
     * owns no hand-off and is never a session's [InteractiveFlowSession.initiatingPurpose].
     */
    PASSWORD_RESET
}
