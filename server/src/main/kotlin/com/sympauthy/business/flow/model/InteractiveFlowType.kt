package com.sympauthy.business.flow.model

/**
 * The flow an [InteractiveFlowSession] runs: what it was started for, by whatever started it.
 *
 * Decided when the session starts and never changed. Each value selects the handler that owns how its session hands
 * the end-user back and what completing it does for whoever started it, while the session's [InteractiveFlowPurpose]s
 * are what the end-user goes through on the way. Which purposes a session of each flow starts with is the start's
 * own; see `docs/design/interactive-flow.md`.
 */
enum class InteractiveFlowType {
    /**
     * The OAuth2 / OpenID Connect authorization a client asked for at `/api/oauth2/authorize`. Its session starts
     * with [InteractiveFlowPurpose.SIGN_IN], or [InteractiveFlowPurpose.SIGN_UP] where an invitation brought the
     * end-user, then [InteractiveFlowPurpose.CLAIMS]; completing it grants the scopes and issues the authorization
     * code, handed to the client once.
     */
    OAUTH2_AUTHORIZE,

    /**
     * An enrollment of a multi-factor authentication method a client, or an administrator, started for a user. Its
     * session starts with [InteractiveFlowPurpose.CONFIRM], then [InteractiveFlowPurpose.MFA_ENROLLMENT], and
     * returns the end-user to a page the client declared.
     */
    MFA_ENROLLMENT,

    /**
     * A link of a third-party identity provider a client, or an administrator, started for a user. Its session
     * starts with [InteractiveFlowPurpose.CONFIRM], then [InteractiveFlowPurpose.REAUTHENTICATION], then
     * [InteractiveFlowPurpose.LINK_PROVIDER], and returns the end-user to a page the client declared.
     */
    LINK_PROVIDER
}
