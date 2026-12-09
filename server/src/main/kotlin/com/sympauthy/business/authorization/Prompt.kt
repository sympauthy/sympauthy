package com.sympauthy.business.authorization

/**
 * A value of the `prompt` parameter of an authorization request this server serves, OpenID Connect Core §3.1.2.1.
 *
 * This set is what the discovery document advertises under `prompt_values_supported`, and what the authorize
 * endpoint reads: a value missing from it is ignored, as §3.1.2.1 lets a server ignore a value it does not
 * understand, except beside `none`, where it is another value and the request is refused. What each value is
 * answered with is `docs/design/oauth2-authorization.md`.
 *
 * @see <a href="https://openid.net/specs/openid-connect-core-1_0.html#AuthRequest">Authentication Request</a>
 */
enum class Prompt {

    /**
     * The end-user is to be shown no page. With no session kept between authorizations, they can never be signed
     * in without one, so the request is answered `login_required`.
     */
    NONE,

    /**
     * The end-user is to authenticate again, which every authorization has them do.
     */
    LOGIN,

    /**
     * The end-user is to choose an account, which every authorization lets them do by signing in to it.
     */
    SELECT_ACCOUNT
}
