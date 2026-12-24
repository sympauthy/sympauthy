package com.sympauthy.business.client

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.scope.EnabledScope

data class Client(
    val id: String,

    /**
     * The name a person and an operator read the client under, in every language. null where the
     * configuration gives it none, and the client is then shown by its [id].
     */
    val displayName: String? = null,

    val secret: String?,

    /**
     * The [Audience] this client belongs to.
     * Its first-party clients share the person's consent, and scopes/claims can be restricted per audience.
     */
    val audience: Audience,

    /**
     * Whether this client is one of its audience's own applications or an outside party, which decides whose consent
     * it acts under. The configuration states it for every client, and no template can state it for one.
     */
    val kind: ClientKind = ClientKind.FIRST_PARTY,

    /**
     * Whether this client is a public client (e.g. SPA, mobile app, CLI tool).
     * Public clients cannot hold credentials securely and must use PKCE for authorization code flows.
     */
    val public: Boolean = false,

    /**
     * Set of [GrantType] that this client is allowed to use.
     */
    val allowedGrantTypes: Set<GrantType>,

    /**
     * The [AuthorizationFlow] the user will go through when redirected to the authorization server by this [Client]
     * for an OAuth2 authorization code flow.
     * null if the client does not support OAuth2 authorization code flow.
     */
    val authorizationFlow: AuthorizationFlow?,

    /**
     * List of redirect URIs that are authorized to be used as a redirect_uri for the OAuth2 authorize endpoint.
     * Compared using exact string matching per OAuth 2.1 (section 7.5.3), the port of a loopback address
     * aside — see `docs/design/security.md`.
     * Empty if the client does not support the authorization code flow.
     *
     * > [OAuth 2.0 Security Best Current Practice](https://www.ietf.org/archive/id/draft-ietf-oauth-security-topics-25.html#name-redirect-uri-validation-att)
     */
    val allowedRedirectUris: List<String> = emptyList(),

    /**
     * Where a person lands after a flow this client, or an administrator for it, started — such as enrolling a
     * second factor — when the request starting it names no return URI. null where the configuration declares
     * none, and such a request is then refused.
     *
     * Never a destination for an authorization code: those go only to [allowedRedirectUris].
     */
    val returnUri: String? = null,

    /**
     * The return URIs a request starting a flow may name besides [returnUri], compared as [allowedRedirectUris]
     * are.
     */
    val allowedReturnUris: List<String> = emptyList(),

    /**
     * The URIs a logout request may name as its `post_logout_redirect_uri`, compared as [allowedRedirectUris]
     * are. Empty where the configuration declares none, and every logout of this client is then refused.
     *
     * Never read for [allowedRedirectUris] nor they for it — see `docs/design/security.md`.
     */
    val allowedPostLogoutRedirectUris: List<String> = emptyList(),

    /**
     * Set of [EnabledScope] that can be issued to a token request by this [Client].
     * When null, all scopes are allowed.
     */
    val allowedScopes: Set<EnabledScope>? = null,

    /**
     * List of [EnabledScope] that are issued by default to a token request by this [Client] if the
     * [Client] did not provide them explicitly to the authorization endpoint.
     *
     * Every one of them is in [allowedScopes] where that is set: a configuration defaulting to a
     * scope it does not allow is refused by `ClientsConfigValidator`, so nothing reading these has
     * to put them through the allowed set a second time.
     */
    val defaultScopes: List<EnabledScope>? = null,

    /**
     * The receivers this client's callbacks go to, written on the client or inherited from its template. Each
     * receives every callback it declares, for this client.
     */
    val receivers: List<Receiver> = emptyList(),

    /**
     * What an authorization does when [authorizationWebhookReceiver] cannot answer. Followed only where there is one.
     */
    val authorizationWebhookOnFailure: AuthorizationWebhookOnFailure = AuthorizationWebhookOnFailure.DENY_ALL
) {
    /**
     * The one of [receivers] declaring [Callback.AUTHORIZATION], which authorization decisions are delegated to
     * before scope granting rules apply. null where none of them declares it.
     */
    val authorizationWebhookReceiver: Receiver?
        get() = receivers.firstOrNull { it.receives(Callback.AUTHORIZATION) }

    /**
     * The one of [receivers] declaring [Callback.SHARED_SIGNALS], which the client's stream is pushed to. null where
     * none of them declares it, and the client has no stream.
     */
    val sharedSignalsReceiver: Receiver?
        get() = receivers.firstOrNull { it.receives(Callback.SHARED_SIGNALS) }

    fun supportsGrantType(grantType: GrantType): Boolean = grantType in allowedGrantTypes

    /**
     * Whether an authorization of this client asks the person, on the consent page, for the consentable scopes they
     * have not consented to yet: always for a third-party client, and for a first-party client where its audience's
     * consent is [FirstPartyConsent.PROMPTED].
     */
    val asksConsent: Boolean
        get() = kind == ClientKind.THIRD_PARTY || audience.firstPartyConsent == FirstPartyConsent.PROMPTED

    /**
     * Identifier of the client the consent this client acts under is given to: its own where it is third-party, and
     * null where it is first-party and acts under the consent its audience's first-party clients share.
     */
    val consentClientId: String?
        get() = id.takeIf { kind == ClientKind.THIRD_PARTY }
}
