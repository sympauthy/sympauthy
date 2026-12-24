package com.sympauthy.business.flow

import com.sympauthy.business.flow.step.confirm.InteractiveFlowSessionStepConfirm
import com.sympauthy.business.flow.step.linkprovider.InteractiveFlowSessionStepLinkProvider
import com.sympauthy.business.flow.step.passwordreset.InteractiveFlowSessionStepPasswordReset
import com.sympauthy.business.flow.step.reauthentication.InteractiveFlowSessionStepReauthentication

/**
 * A step an [InteractiveFlowSession] goes through: one page the end-user is sent to on the way to what the
 * [InteractiveFlowType] the session runs is for.
 *
 * A session carries an ordered list of steps; each value selects the handler that tells the engine whether the step
 * still needs its page ([InteractiveFlowStepPage]) and the writes it makes on completion, where it makes any. Which
 * role a step plays in a session — a gate in front of another, a follow-up right after another — is
 * `docs/design/interactive-flow.md`.
 */
enum class InteractiveFlowStep {
    /**
     * A gate the signed-in end-user must clear before the rest of the session runs: they must explicitly approve an
     * action a client (or an administrator) initiated on their behalf, on the confirm page
     * ([InteractiveFlowStepPage.Confirm]). Put first in the session of a type started on their behalf (e.g.
     * [InteractiveFlowType.MFA_ENROLLMENT]). What is being confirmed is described by the session's attached confirm
     * record ([InteractiveFlowSessionStepConfirm]).
     */
    CONFIRM,

    /**
     * The end-user must sign in, on the sign-in page ([InteractiveFlowStepPage.SignIn]). Settled once the session
     * holds an account, however it came to hold it: a password signed in or signed up with, a provider's callback
     * that found an account or created one, a password reset's code, a re-authentication's proof.
     *
     * Its follow-up is the second factor the account it settled calls for ([MFA_CHALLENGE] or [MFA_ENROLLMENT]),
     * inserted right after it.
     */
    SIGN_IN,

    /**
     * The end-user must sign up, on the sign-up page ([InteractiveFlowStepPage.SignUp]) — the sign-in page where the
     * configured flow declares no sign-up page. Settled as [SIGN_IN] is, once the session holds an account, so an
     * end-user signing in to an existing account settles it too.
     *
     * Its follow-up is the second factor the account it settled calls for, as [SIGN_IN]'s is.
     */
    SIGN_UP,

    /**
     * The end-user must consent to the consentable scopes an authorization asks for, on the consent page
     * ([InteractiveFlowStepPage.Consent]): accepting every one of them, or leaving the flow. Right after the step
     * establishing the account and its second factor, since which scopes are new depends on whose account it is, and
     * before [CLAIMS], which collects the claims of the scopes consented.
     *
     * Its page is needed where the client is third-party, or first-party of an audience whose first-party consent is
     * prompted, and a consentable scope asked is not one the end-user accepted on the page before — or for every one
     * of them where the request carried `prompt=consent`. Settled once the end-user accepts, or where no page is
     * needed. What they accepted is kept on the session's attached consent record
     * ([com.sympauthy.business.flow.step.consent.InteractiveFlowSessionStepConsent]) and recorded in their consent
     * only once the session completes.
     */
    CONSENT,

    /**
     * The end-user must give the claims the audience of the client still lacks, on the claims page
     * ([InteractiveFlowStepPage.CollectClaims]). Settled once every identifier claim and every claim the audience
     * requires within the scopes consented holds a value, and every claim the invitation proposes is answered.
     *
     * It acts on nothing while the session's account still has to pass its second factor, since the page shows and
     * changes the values the account holds.
     */
    CLAIMS,

    /**
     * The end-user must validate the claims to validate, on the claim validation page
     * ([InteractiveFlowStepPage.ValidateClaims]), one media at a time. Settled once no claim holding a value waits to
     * be validated. Right after [CLAIMS], so a value changed there is the one this validates.
     *
     * It acts on nothing while the session's account still has to pass its second factor, as [CLAIMS] does.
     */
    CLAIMS_VALIDATION,

    /**
     * The end-user must pick the multi-factor authentication method to enroll, or skip the enrollment where it is
     * optional, on the enrollment selection page ([InteractiveFlowStepPage.MfaSelectionForEnrollment]). Inserted
     * right after [SIGN_IN] or [SIGN_UP] where the account signed up in this session or the deployment requires one,
     * or started by an [InteractiveFlowType.MFA_ENROLLMENT] type.
     *
     * Settled once a method's step follows it, or the enrollment is skipped. Where there is nothing to pick between,
     * it presents no page and its follow-up is the one method's step ([TOTP_ENROLLMENT] or [PASSKEY_ENROLLMENT]).
     * Once a method is enrolled, the page is presented again, offering the other method and a skip, until the
     * end-user enrolls it or skips it.
     */
    MFA_ENROLLMENT,

    /**
     * The end-user must enroll a TOTP authenticator, on the TOTP enrollment page
     * ([InteractiveFlowStepPage.MfaTotpEnroll]). Settled once the enrollment is confirmed, which passes the session's
     * second factor. Put right after [MFA_ENROLLMENT] as its follow-up, or when the end-user confirms a TOTP
     * enrollment from the selection page.
     */
    TOTP_ENROLLMENT,

    /**
     * The end-user must enroll a passkey, on the passkey enrollment page ([InteractiveFlowStepPage.MfaPasskeyEnroll]).
     * Settled once a passkey is registered, which passes the session's second factor. Put right after
     * [MFA_ENROLLMENT] as its follow-up, or when the end-user registers a passkey from the selection page.
     */
    PASSKEY_ENROLLMENT,

    /**
     * The end-user must pick the enrolled multi-factor authentication method to answer, on the challenge selection
     * page ([InteractiveFlowStepPage.MfaSelectionForChallenge]). Inserted right after the step that established an
     * enrolled account ([SIGN_IN], [SIGN_UP] or [REAUTHENTICATION]).
     *
     * Settled once a method's step follows it. Where there is nothing to pick between, it presents no page and its
     * follow-up is the one method's step ([TOTP_CHALLENGE] or [PASSKEY_CHALLENGE]).
     */
    MFA_CHALLENGE,

    /**
     * The end-user must answer a TOTP challenge, on the TOTP challenge page
     * ([InteractiveFlowStepPage.MfaTotpChallenge]). Settled once a code is accepted, which passes the session's second
     * factor. Put right after [MFA_CHALLENGE] as its follow-up, or when the end-user answers a TOTP challenge from the
     * selection page.
     */
    TOTP_CHALLENGE,

    /**
     * The end-user must answer the challenge of their second factor with one of their passkeys, on the passkey
     * challenge page ([InteractiveFlowStepPage.MfaPasskeyChallenge]). Settled once a passkey of the account verifies,
     * which passes the session's second factor. Put right after [MFA_CHALLENGE] as its follow-up, or when the end-user
     * answers with a passkey from the selection page.
     */
    PASSKEY_CHALLENGE,

    /**
     * A gate that makes the end-user prove they control the account its re-authentication record
     * ([InteractiveFlowSessionStepReauthentication]) names, before a sensitive step proceeds. It shares the sign-in
     * page ([InteractiveFlowStepPage.SignIn]), which names the account to prove on it.
     *
     * It applies a credential with **prove, never establish another** semantics: the authenticated credential must
     * resolve to the named account (fail on mismatch). Where the session already has that account as its
     * [OnGoingInteractiveFlowSession.userId], it is left as it is; where the session has no user yet, proving the
     * account is what signs it in, and nothing else can. Only the credentials the account already has are offered
     * (password if set, providers already linked to it). When the account is MFA-enrolled, a fresh [MFA_CHALLENGE] is
     * inserted right after it so re-authentication is at least as strong as the account's own login.
     *
     * Put in front of the sensitive step it guards, on a session that may or may not have a user yet.
     */
    REAUTHENTICATION,

    /**
     * Link a third-party identity provider to the end-user's account, fixed as the session's
     * [OnGoingInteractiveFlowSession.userId] by the time this step runs. Its page is the target provider's own
     * authorization page ([InteractiveFlowStepPage.AuthorizeProvider]), which no configured flow declares — the
     * provider's id, and the only subject it may link where there is one, are stored on the session's attached link
     * record ([InteractiveFlowSessionStepLinkProvider]) — and on the provider callback the resolved subject is linked
     * to that user, subject to hard-fail conflict checks (the subject, or an identifier claim, already owned by another
     * account).
     *
     * Always gated by a [REAUTHENTICATION] step: linking a provider mints a durable login credential, so the
     * browser must prove it genuinely owns the account before the link commits. It is started by an
     * [InteractiveFlowType.LINK_PROVIDER] type, driven behind a [CONFIRM] gate, or stands as a gate in front of the
     * steps of another type. Where its record binds a subject, only that identity is linked.
     */
    LINK_PROVIDER,

    /**
     * The end-user asks to reset a password they forgot rather than sign in with it, on the reset page
     * ([InteractiveFlowStepPage.ResetPassword]) the sign-in page links to. Settled once an identifier is submitted,
     * which puts it, then [PASSWORD_RESET_VALIDATION] and [PASSWORD_RESET_CHOICE], in front of [SIGN_IN]: a gate the
     * end-user's request adds, rather than something the session or the configuration implies.
     *
     * The three share the session's attached password reset record ([InteractiveFlowSessionStepPasswordReset]).
     */
    PASSWORD_RESET,

    /**
     * The end-user types the code sent to the proven email address of the account holding the identifier they asked
     * a reset for, on the reset code page ([InteractiveFlowStepPage.ResetPasswordValidate]). The code establishes
     * [OnGoingInteractiveFlowSession.userId] as a password sign-in does, so the session then continues as after one,
     * a second factor included. Settled once a code proves the account, and on a session whose user is established
     * otherwise, by a sign-in before any code was proven.
     */
    PASSWORD_RESET_VALIDATION,

    /**
     * The end-user chooses the new password of the account a reset code proved, on the new password page
     * ([InteractiveFlowStepPage.ResetPasswordChoose]). Settled once one is chosen, or where no code proved the
     * session's account. The new password replaces the account's others, and the grants they opened are revoked,
     * only once the session completes.
     */
    PASSWORD_RESET_CHOICE
}
