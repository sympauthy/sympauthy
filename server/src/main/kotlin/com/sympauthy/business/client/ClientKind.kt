package com.sympauthy.business.client

/**
 * Who a [Client] is to its audience, which decides whose consent it acts under. See `docs/design/claims.md`.
 */
enum class ClientKind {
    /**
     * One of the audience's own applications. It acts under the person's consent for the audience, which every
     * first-party client of the audience shares, and the audience's [com.sympauthy.business.audience.FirstPartyConsent]
     * says whether that consent is asked on a page.
     */
    FIRST_PARTY,

    /**
     * An outside party the audience lets in. It acts under a consent of its own, given to it alone and always asked on
     * the consent page.
     */
    THIRD_PARTY
}
