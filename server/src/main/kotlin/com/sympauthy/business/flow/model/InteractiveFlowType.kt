package com.sympauthy.business.flow.model

/**
 * The type of flow an [InteractiveFlowSession] runs: what the session is for — what whoever started it wants the
 * end-user to achieve.
 *
 * Decided when the session starts and never changed. Each value selects the handler that owns how its session hands
 * the end-user back and what completing it does for whoever started it, while the session's [InteractiveFlowStep]s
 * are what the end-user goes through on the way. Which steps a session of each type starts with is the start's
 * own; see `docs/design/interactive-flow.md`.
 */
enum class InteractiveFlowType {
    /**
     * The OAuth2 / OpenID Connect authorization a client asked for at `/api/oauth2/authorize`. Its session starts
     * with [InteractiveFlowStep.SIGN_IN], or [InteractiveFlowStep.SIGN_UP] where an invitation brought the
     * end-user, then [InteractiveFlowStep.CLAIMS] and [InteractiveFlowStep.CLAIMS_VALIDATION]; completing it grants
     * the scopes and issues the authorization code, handed to the client once.
     */
    OAUTH2_AUTHORIZE,

    /**
     * An enrollment of a multi-factor authentication method a client, or an administrator, started for a user. Its
     * session starts with [InteractiveFlowStep.CONFIRM], then [InteractiveFlowStep.MFA_ENROLLMENT], and
     * returns the end-user to a page the client declared.
     */
    MFA_ENROLLMENT,

    /**
     * A link of a third-party identity provider a client, or an administrator, started for a user. Its session
     * starts with [InteractiveFlowStep.CONFIRM], then [InteractiveFlowStep.REAUTHENTICATION], then
     * [InteractiveFlowStep.LINK_PROVIDER], and returns the end-user to a page the client declared.
     */
    LINK_PROVIDER
}
