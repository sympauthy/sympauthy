package com.sympauthy.business.audience

/**
 * An audience that groups client applications.
 *
 * Its first-party clients share the person's consent, and scopes/claims can be optionally restricted to a specific
 * audience for isolation. A third-party client of the audience acts under a consent of its own; see
 * `docs/design/claims.md`.
 */
data class Audience(
    /**
     * Unique identifier of this audience, as defined in the YAML configuration.
     */
    val id: String,
    /**
     * Value used as the `aud` claim in access and refresh tokens issued for clients
     * belonging to this audience. Defaults to [id] if not explicitly configured.
     */
    val tokenAudience: String,
    /**
     * Whether open registration is enabled for this audience.
     * When true, any user can create an account through the sign-up flow.
     */
    val signUpEnabled: Boolean = true,
    /**
     * Whether invitation-based registration is enabled for this audience.
     * When true, invitations can be created and used to register. When false, an invitation an interactive flow
     * session bound while it was true is refused at its next use rather than redeemed.
     */
    val invitationEnabled: Boolean = false,
    /**
     * How the consent the first-party clients of this audience share is obtained. The configuration states it for
     * every audience, and supplies no value of its own.
     */
    val firstPartyConsent: FirstPartyConsent
)
