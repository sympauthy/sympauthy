package com.sympauthy.business.audience

/**
 * How the consent the first-party clients of an [Audience] share is obtained. A third-party client's consent is
 * always asked, whatever this says. See `docs/design/claims.md`.
 */
enum class FirstPartyConsent {
    /** The scopes are consented without a page. */
    AUTOMATIC,

    /** The person is shown the consent page for the scopes they have not consented to yet. */
    PROMPTED
}
