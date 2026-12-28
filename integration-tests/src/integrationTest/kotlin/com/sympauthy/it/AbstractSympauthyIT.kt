package com.sympauthy.it

import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.util.JSONObjectUtils
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.api.Oauth2Api
import com.sympauthy.api.client.api.OpeniddiscoveryApi
import com.sympauthy.api.client.model.AdminConsentResource
import com.sympauthy.api.client.model.GetTokensRequestGrantType
import com.sympauthy.api.client.model.IntrospectionResource
import com.sympauthy.api.client.model.OpenIdConfigurationResource
import com.sympauthy.api.client.model.TokenResource
import com.sympauthy.it.client.BearerTokenHolder
import com.sympauthy.it.client.FlowStateHolder
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.AuthorizationResult
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.context.ApplicationContext
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.assertThrows
import org.testcontainers.images.builder.Transferable
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared support for the container-starting integration tests, holding what reads a container or the configuration
 * of one: the configuration fragments a deployment is composed of, the container lifecycle with log capture on
 * failure, the generated client hosted against a container, and the flows and token requests driven through it.
 * What reads neither is a top-level function of this package.
 *
 * Each scenario boots a fresh container per [Database].
 */
abstract class AbstractSympauthyIT {

    protected val clientId: String = "test-app"

    // --- Configuration fixtures ---------------------------------------------------------------------

    /**
     * Password auth with an email identifier, which every scenario's deployment is built on: it is what
     * makes a sign-up and a sign-in possible at all.
     *
     * Compose anything else onto it with [and] rather than with `+`: a scenario adding, say,
     * `auth.token.refresh-enabled` with `plus` replaces the whole `auth` subtree and silently takes the
     * password authentication with it.
     */
    protected fun passwordAuthConfig(): Map<String, Any> = mapOf(
        "auth" to mapOf(
            "by-password" to mapOf("enabled" to true),
            "identifier-claims" to listOf("email"),
        ),
        "claims" to mapOf("email" to mapOf("enabled" to true)),
    )

    /**
     * This configuration with [override] merged into it subtree by subtree: a map meets the map under the
     * same key, and any other value replaces what was there. It is what composing two configuration
     * fragments means, since the ones here share the `auth`, `claims` and `clients` keys and each
     * contributes different members of them.
     */
    protected infix fun Map<String, Any>.and(override: Map<String, Any>): Map<String, Any> {
        val merged = LinkedHashMap<String, Any>(this)
        for ((key, overrideValue) in override) {
            val baseValue = merged[key]
            merged[key] = if (baseValue is Map<*, *> && overrideValue is Map<*, *>) {
                @Suppress("UNCHECKED_CAST")
                (baseValue as Map<String, Any>) and (overrideValue as Map<String, Any>)
            } else {
                overrideValue
            }
        }
        return merged
    }

    /**
     * Password auth with an email identifier, plus the client of [registry] — wired to the mock frontend's callback
     * and flow id, allowed and defaulted to [scopes], and of [kind]: `first-party` or `third-party`. The client is
     * public or confidential according to [InteractiveFlowRegistry.client], and allowed every grant its kind can use:
     * a confidential client also carries its secret and the `client_credentials` grant. Only the `flows.<id>`
     * definition is contributed by `withFlows`.
     *
     * Composing two of them with [and] declares both clients.
     */
    protected fun config(
        registry: InteractiveFlowRegistry,
        scopes: List<String> = listOf("openid"),
        kind: String = "first-party",
    ): Map<String, Any> {
        val clientConfig = if (registry.client().isPublic) {
            publicClientConfig(registry, scopes, kind)
        } else {
            confidentialClientConfig(registry, scopes, kind)
        }
        return passwordAuthConfig() and mapOf("clients" to mapOf(registry.clientId() to clientConfig))
    }

    /** A public client of [kind] owning [registry]'s flow, allowed and defaulted to [scopes]. */
    private fun publicClientConfig(registry: InteractiveFlowRegistry, scopes: List<String>, kind: String) =
        mapOf(
            "kind" to kind,
            "public" to true,
            "authorizationFlow" to registry.flowId(),
            "allowed-grant-types" to listOf("authorization_code", "refresh_token"),
            "allowed-scopes" to scopes,
            "default-scopes" to scopes,
            "allowed-redirect-uris" to listOf(registry.redirectUri()),
        )

    /**
     * A confidential client of [kind] owning [registry]'s flow and authenticating with its secret, allowed and
     * defaulted to [scopes].
     */
    private fun confidentialClientConfig(registry: InteractiveFlowRegistry, scopes: List<String>, kind: String) =
        mapOf(
            "kind" to kind,
            "public" to false,
            "secret" to requireSecret(registry),
            "authorizationFlow" to registry.flowId(),
            "allowed-grant-types" to listOf("authorization_code", "refresh_token", "client_credentials"),
            "allowed-scopes" to scopes,
            "default-scopes" to scopes,
            "allowed-redirect-uris" to listOf(registry.redirectUri()),
        )

    /** The confidential client [clientId], authenticating with [CLIENT_SECRET]. */
    protected fun confidentialClient(): Client = Client.confidentialClient(clientId, CLIENT_SECRET)

    // --- Container lifecycle ------------------------------------------------------------------------

    /**
     * A mock frontend for [client], whose authorize request asks for [scopes], serving the flow [flowId] — or the
     * library's `default`, where it is null. Two registries of one container cannot both serve `default`: they
     * declare the same flow's pages, and a run through one of them breaks, so a scenario with several gives each but
     * one a [flowId].
     */
    protected fun registry(
        client: Client = Client.publicClient(clientId),
        scopes: List<String> = listOf("openid"),
        flowId: String? = null,
    ): InteractiveFlowRegistry = InteractiveFlowRegistry.forClient(client)
        .withScopes(*scopes.toTypedArray())
        .let { registry -> flowId?.let(registry::withFlowId) ?: registry }

    /**
     * A configured, not-yet-started [sympauthy] backed by [fixture], running [config] over [TLS_ENDS_NOWHERE] and
     * serving the mock frontend of each of [registries] — one `withFlows` apiece, so a scenario driving two clients
     * passes both and each resolves its own pages.
     */
    protected fun container(
        fixture: DatabaseFixture,
        config: Map<String, Any>,
        vararg registries: InteractiveFlowRegistry,
        sympauthy: SympauthyContainer = SympauthyContainer(SympauthyImage.resolve()),
    ): SympauthyContainer = registries.fold(
        fixture.applyTo(sympauthy.withConfig(TLS_ENDS_NOWHERE and config)),
    ) { container, registry -> container.withFlows(registry) }

    /**
     * Starts a SympAuthy container backed by [database] with the mock flow frontend of [client] attached, runs
     * [block] against it, and always tears both down. Its configuration is [config] for that client, allowed and
     * defaulted to [scopes], with [extraConfig] merged over it.
     */
    protected fun withContainer(
        database: Database,
        extraConfig: Map<String, Any> = emptyMap(),
        client: Client = Client.publicClient(clientId),
        scopes: List<String> = listOf("openid"),
        block: (SympauthyContainer, InteractiveFlowRegistry) -> Unit,
    ) = withCustomContainer(
        database,
        listOf({ registry(client, scopes) }),
        build = { fixture, (registry) -> container(fixture, config(registry, scopes) and extraConfig, registry) },
    ) { sympauthy, (registry) -> block(sympauthy, registry) }

    /**
     * Starts a caller-configured container against [database], runs [block], and always tears down — dumping the
     * container logs to stderr on failure, to make CI diagnostics actionable. [build] receives [fixture] — the one
     * [database] creates, unless the scenario passes another — and the registry each of [registries] builds, and
     * must return the fully configured, not-yet-started container, typically [container]. A `withAdminClient`
     * inside [build] sets the scopes of its registry itself, which then win.
     *
     * Each registry is built once [fixture] and the registries before it are open, and everything is closed with
     * the rest, so a failure while setting up closes whatever was already started.
     */
    protected fun withCustomContainer(
        database: Database,
        registries: List<() -> InteractiveFlowRegistry> = listOf({ registry() }),
        fixture: DatabaseFixture = database.createFixture(),
        build: (DatabaseFixture, List<InteractiveFlowRegistry>) -> SympauthyContainer,
        block: (SympauthyContainer, List<InteractiveFlowRegistry>) -> Unit,
    ) {
        fixture.use {
            registries.openAll { opened ->
                build(fixture, opened).use { sympauthy ->
                    sympauthy.start()
                    try {
                        block(sympauthy, opened)
                    } catch (failure: Throwable) {
                        System.err.println("=== SYMPAUTHY CONTAINER LOGS ===")
                        System.err.println(runCatching { sympauthy.logs }.getOrElse { "(logs unavailable: $it)" })
                        throw failure
                    }
                }
            }
        }
    }

    /**
     * Starts a container with the admin enabled, whose one client is the admin client of the registry handed to
     * [block], granted [adminScopes] and allowed to redeem the first-admin bootstrap invitation.
     */
    protected fun withAdminContainer(
        database: Database,
        vararg adminScopes: String,
        block: (SympauthyContainer, InteractiveFlowRegistry) -> Unit,
    ) = withCustomContainer(
        database,
        build = { fixture, (admin) ->
            container(fixture, passwordAuthConfig(), admin).withAdmin().withAdminClient(admin, *adminScopes)
        },
    ) { sympauthy, (admin) -> block(sympauthy, admin) }

    /**
     * Starts a container holding two clients, and runs [block] with the registry of each: the admin client
     * [ADMIN_CLIENT_ID], granted [adminScopes], and the confidential client [APP_CLIENT_ID] a person signs in
     * through, whose authorization asks for [appScopes] and whose configuration has [appConfig] merged over it.
     */
    protected fun withAdminAndApp(
        database: Database,
        vararg adminScopes: String,
        appConfig: Map<String, Any> = emptyMap(),
        appScopes: List<String> = listOf("openid"),
        block: (SympauthyContainer, InteractiveFlowRegistry, InteractiveFlowRegistry) -> Unit,
    ) = withCustomContainer(
        database,
        listOf(
            { registry(Client.publicClient(ADMIN_CLIENT_ID)) },
            { registry(Client.confidentialClient(APP_CLIENT_ID, CLIENT_SECRET), appScopes, APP_FLOW_ID) },
        ),
        build = { fixture, (admin, app) ->
            container(fixture, config(app, appScopes) and appConfig, admin, app)
                .withAdmin()
                .withAdminClient(admin, *adminScopes)
        },
    ) { sympauthy, (admin, app) -> block(sympauthy, admin, app) }

    /**
     * Starts a container whose `ui` section holds each of [ui], with the admin turned off and [SVG] copied to
     * [LOGO_PATH], and runs [block] against it.
     */
    protected fun withBrandedContainer(
        database: Database,
        vararg ui: Pair<String, Any>,
        block: (SympauthyContainer) -> Unit,
    ) = withCustomContainer(
        database,
        build = { fixture, (registry) ->
            container(fixture, config(registry) and ADMIN_TURNED_OFF and mapOf("ui" to mapOf(*ui)), registry)
                .withCopyToContainer(Transferable.of(SVG), LOGO_PATH)
        },
    ) { sympauthy, _ -> block(sympauthy) }

    // --- Generated OpenAPI client -------------------------------------------------------------------

    /**
     * Runs [block] with a Micronaut [ApplicationContext] hosting the OpenAPI client generated from the
     * server's contract, wired to the running [sympauthy] container (the `@Client("sympauthy")` service
     * URL is bound to the container's mapped address). When [token] is non-null it is attached as a bearer
     * token to every client request (see `BearerTokenClientFilter`), and when [state] is non-null it is
     * attached to every flow-surface request where the server reads it (see `FlowStateClientFilter`). The
     * context is closed on exit.
     *
     * Obtain the typed API beans inside the block, e.g. `ctx.getBean(AdminApi::class.java)`; their methods
     * return `reactor.core.publisher.Mono`, so call `.block()` to get the deserialized resource.
     *
     * The client's JSON codec also reads [JWK_SET_MEDIA_TYPE], the type the key set is answered with
     * first: the codec reads only `application/json` unless told otherwise.
     */
    protected fun <T> withApiClient(
        sympauthy: SympauthyContainer,
        token: String? = null,
        state: String? = null,
        block: (ApplicationContext) -> T,
    ): T = ApplicationContext.run(
        mapOf(
            "micronaut.http.services.sympauthy.url" to sympauthy.baseUrl,
            "micronaut.codec.json.additional-types" to listOf(JWK_SET_MEDIA_TYPE),
        ),
    ).use { ctx ->
        ctx.getBean(BearerTokenHolder::class.java).token = token
        ctx.getBean(FlowStateHolder::class.java).state = state
        block(ctx)
    }

    // --- Driving a flow -----------------------------------------------------------------------------

    /** Signs a person up through [registry]'s flow with [credentials], and answers the authorization. */
    protected fun signUp(
        registry: InteractiveFlowRegistry,
        email: String = DEFAULT_EMAIL,
        password: String = DEFAULT_PASSWORD,
    ): AuthorizationResult = registry.newFlow()
        .withSignUpHandler { credentials(email, password) }
        .run()

    /** Signs a person up as [signUp] does, and exchanges the code it yields for tokens with [exchange]. */
    protected fun signUpAndExchange(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        email: String = DEFAULT_EMAIL,
        password: String = DEFAULT_PASSWORD,
    ): TokenResource = exchange(sympauthy, registry, signUp(registry, email, password))

    /**
     * Redeems the `first-admin` bootstrap invitation through [registry]'s flow, signing [email] up with the
     * default password, and answers the access token its code is exchanged for.
     */
    protected fun signUpFirstAdmin(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        email: String = ADMIN_EMAIL,
    ): String {
        val signedUp = registry.newFlow()
            .withInvitationToken(sympauthy.getBootstrapInvitationToken("first-admin"))
            .withSignUpHandler { credentials(email) }
            .run()
        return exchange(sympauthy, registry, signedUp).accessToken
    }

    /** Signs [login] in with [password] through [registry]'s flow, and answers the tokens its code is exchanged for. */
    protected fun signInAndExchange(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        login: String = DEFAULT_EMAIL,
        password: String = DEFAULT_PASSWORD,
    ): TokenResource = exchange(
        sympauthy, registry,
        registry.newFlow().withSignInHandler { Credentials.of(login, password) }.run(),
    )

    /** The id token of a complete sign-in with [login], as the server signed it. */
    protected fun signIn(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        login: String,
        password: String = DEFAULT_PASSWORD,
    ): String = requireNotNull(signInAndExchange(sympauthy, registry, login, password).idToken) {
        "the openid scope should yield an id_token for '$login'"
    }

    /** The subject of [idToken], read off the claims [verifyIdTokenSignature] validated. */
    protected fun subjectOf(sympauthy: SympauthyContainer, idToken: String?): String =
        verifyIdTokenSignature(sympauthy, requireIdToken(idToken)).subject

    /**
     * A valid authorization request URL for the mock frontend's public client, carrying the challenge of
     * a fresh PKCE pair nobody holds. It echoes [CLIENT_STATE] back on the redirect it ends at. Each of
     * [params] is added to the request, or replaces the parameter of that name.
     */
    protected fun authorizeUrl(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        params: Map<String, String> = emptyMap(),
    ): String {
        val params = linkedMapOf(
            "response_type" to "code",
            "client_id" to registry.clientId(),
            "redirect_uri" to registry.redirectUri(),
            "scope" to "openid",
            "state" to CLIENT_STATE,
            "code_challenge" to generatePkce().challenge,
            "code_challenge_method" to "S256",
        ) + params
        return "${discovery(sympauthy).authorizationEndpoint}?${query(params)}"
    }

    /**
     * The [internalState] the authorization request [authorizeUrl] builds with [params] is answered with, which the
     * state-secured flow endpoints are driven with.
     */
    protected fun authorizationState(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        params: Map<String, String> = emptyMap(),
    ): String = internalState(httpGet(authorizeUrl(sympauthy, registry, params)))

    /**
     * Revokes, as the administrator holding [adminToken], the one active consent of [userId] that [which] picks out,
     * failing with every consent listed when none or several do.
     */
    protected fun revokeConsent(
        sympauthy: SympauthyContainer,
        adminToken: String,
        userId: UUID,
        which: (AdminConsentResource) -> Boolean,
    ) {
        withApiClient(sympauthy, token = adminToken) { ctx ->
            val adminApi = ctx.getBean(AdminApi::class.java)
            val consents = adminApi.listConsents(userId, filter = mutableMapOf()).block()?.consents.orEmpty()
            val consent = consents.singleOrNull { it.revokedAt == null && which(it) }
                ?: fail("one active consent of $userId should be picked out among $consents")
            adminApi.revokeConsent(userId, consent.consentId).block()
        }
    }

    /** The URL of [registry]'s flow page named [page], as the flow declares it to the server. */
    protected fun pageUrl(registry: InteractiveFlowRegistry, page: String): String =
        registry.flowProperties().entries.single { it.key.endsWith(".$page") }.value

    /**
     * The identifier of the one interactive flow session still ongoing, as an administrator holding [token] lists
     * them: the authorization a scenario started after every other had completed.
     */
    protected fun ongoingSessionId(sympauthy: SympauthyContainer, token: String): UUID {
        val listed = withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java)
                .listInteractiveFlowSessions(filter = mutableMapOf("status" to "ongoing"))
                .block()
        } ?: fail("the listing should answer")
        return listed.sessions.singleOrNull()?.id
            ?: fail("exactly one session should be ongoing, were: ${listed.sessions.map { it.id }}")
    }

    // --- Discovery and signatures -------------------------------------------------------------------

    /**
     * The OpenID Connect discovery document served by [sympauthy], read through the generated client and
     * then held: reading it costs an [ApplicationContext] and a round-trip, and a running container does
     * not change what it publishes. Keyed by the container's address, so a scenario starting two of them
     * reads each.
     */
    protected fun discovery(sympauthy: SympauthyContainer): OpenIdConfigurationResource =
        discoveryDocuments.computeIfAbsent(sympauthy.baseUrl) {
            withApiClient(sympauthy) { ctx ->
                ctx.getBean(OpeniddiscoveryApi::class.java).getConfiguration().block()
            } ?: error("discovery endpoint returned an empty body")
        }

    /**
     * Verifies [idToken] is genuinely signed by the key set [sympauthy] publishes, returning the validated
     * claims. Throws if the signature does not verify against that key set.
     */
    protected fun verifyIdTokenSignature(sympauthy: SympauthyContainer, idToken: String): JWTClaimsSet {
        val signedJwt = SignedJWT.parse(idToken)
        val processor = DefaultJWTProcessor<SecurityContext>().apply {
            jwsKeySelector = JWSVerificationKeySelector(signedJwt.header.algorithm, publicKeySet(sympauthy))
        }
        return processor.process(signedJwt, null)
    }

    /**
     * The key set [sympauthy] publishes, read through the generated client and then held, for the reason
     * [discovery] holds the discovery document.
     */
    private fun publicKeySet(sympauthy: SympauthyContainer): JWKSource<SecurityContext> =
        publicKeySets.computeIfAbsent(sympauthy.baseUrl) {
            val keySet = withApiClient(sympauthy) { ctx ->
                ctx.getBean(OpeniddiscoveryApi::class.java).getPublicKey().block()
            } ?: error("the key set endpoint returned an empty body")
            ImmutableJWKSet(JWKSet.parse(keySet))
        }

    // --- Token endpoint -----------------------------------------------------------------------------

    /**
     * Mints a `client_credentials` access token carrying [scopes] through the generated client, for the
     * confidential client [clientId] sending [clientSecret] in the body. A refusal throws.
     */
    protected fun clientCredentialsToken(
        sympauthy: SympauthyContainer,
        clientId: String,
        clientSecret: String,
        vararg scopes: String,
    ): String = withApiClient(sympauthy) { ctx ->
        ctx.getBean(Oauth2Api::class.java).getTokens(
            grantType = GetTokensRequestGrantType.CLIENT_CREDENTIALS,
            scope = scopes.joinToString(" ").ifEmpty { null },
            clientId = clientId,
            clientSecret = clientSecret,
        ).block()
    }?.accessToken ?: error("the client_credentials grant answered an empty body")

    /**
     * [clientCredentialsToken] for [registry]'s own client, which has to be a confidential one. Used to
     * authenticate a client against the client-API endpoints.
     */
    protected fun clientCredentialsToken(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        vararg scopes: String,
    ): String = clientCredentialsToken(sympauthy, registry.clientId(), requireSecret(registry), *scopes)

    /**
     * Exchanges the code of [result] at the token endpoint through the generated client, as [registry]'s
     * client with its credentials in the body — `client_id` alone for a public one — and presenting the
     * verifier of the authorization [result] answers. Answers the tokens issued, and throws on a refusal.
     */
    protected fun exchange(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        result: AuthorizationResult,
    ): TokenResource = withApiClient(sympauthy) { ctx ->
        ctx.getBean(Oauth2Api::class.java).exchange(registry, result).block()
    } ?: error("the code exchange answered an empty body")

    /**
     * Exchanges the code of [result] as [exchange] does, and asserts the token endpoint refuses it with
     * HTTP [status] and [error], reporting [message] when it does not.
     */
    protected fun assertExchangeRefused(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        result: AuthorizationResult,
        status: Int,
        error: String,
        message: String,
    ) {
        withApiClient(sympauthy) { ctx ->
            val refusal = assertThrows<HttpClientResponseException>(message) {
                ctx.getBean(Oauth2Api::class.java).exchange(registry, result).block()
            }
            assertOAuthError(refusal, status, error, message)
        }
    }

    /**
     * The `authorization_code` grant of [result]'s code and verifier, as [registry]'s client with its
     * credentials in the body.
     */
    private fun Oauth2Api.exchange(registry: InteractiveFlowRegistry, result: AuthorizationResult) = getTokens(
        grantType = GetTokensRequestGrantType.AUTHORIZATION_CODE,
        code = requireCode(result),
        clientId = registry.clientId(),
        clientSecret = registry.clientSecret(),
        codeVerifier = result.codeVerifier(),
    )

    /**
     * Posts an `authorization_code` exchange of [result]'s code and verifier for [registry]'s client, as a
     * form built by hand, answering the raw response so a refusal is read rather than thrown. Each entry
     * of [overrides] replaces the form field it names, and a null value removes that field entirely;
     * [headers] are sent beside the form.
     *
     * The request carries `client_id` and no client authentication, so [registry]'s client has to be a
     * public one; a confidential client is answered `invalid_client` before anything else is read.
     */
    protected fun exchangeCode(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        result: AuthorizationResult,
        overrides: Map<String, String?> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse<String> {
        val form = linkedMapOf(
            "grant_type" to "authorization_code",
            "code" to requireCode(result),
            "client_id" to registry.clientId(),
            "code_verifier" to result.codeVerifier(),
        )
        overrides.forEach { (key, value) -> if (value == null) form.remove(key) else form[key] = value }
        return httpPostForm(discovery(sympauthy).tokenEndpoint, form, headers)
    }

    /**
     * Exchanges the code of [result] as [exchangeCode] does, beside a proof signed by [key], and answers the
     * access token issued — bound to that key.
     */
    protected fun exchangeForBoundToken(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        result: AuthorizationResult,
        key: ECKey,
    ): String {
        val response = exchangeCode(
            sympauthy, registry, result,
            headers = mapOf("DPoP" to dpopProof(key, "POST", discovery(sympauthy).tokenEndpoint)),
        )
        assertEquals(200, response.statusCode(), "the code exchange should succeed, body=${response.body()}")
        val body = JSONObjectUtils.parse(response.body())
        assertEquals("DPoP", body["token_type"], "a token request beside a proof should be issued a bound token")
        return body["access_token"] as String
    }

    /** The code [result] captured at the client callback, or a failure saying it carried none. */
    private fun requireCode(result: AuthorizationResult): String =
        checkNotNull(result.code()) { "the flow should have yielded an authorization code" }

    /**
     * Presents [refreshToken] at the token endpoint through the generated client, as [registry]'s client
     * with its credentials in the body — `client_id` alone for a public one — and answers the tokens
     * issued. A refusal throws, there being nothing to read off one.
     */
    protected fun refresh(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        refreshToken: String,
    ): TokenResource = withApiClient(sympauthy) { ctx ->
        ctx.getBean(Oauth2Api::class.java).refresh(registry, refreshToken).block()
    } ?: error("the refresh grant answered an empty body")

    /**
     * Presents [refreshToken] as [refresh] does, and asserts the token endpoint refuses it with HTTP
     * [status] and [error], reporting [message] when it does not.
     */
    protected fun assertRefreshRefused(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        refreshToken: String,
        status: Int,
        error: String,
        message: String,
    ) {
        withApiClient(sympauthy) { ctx ->
            val refusal = assertThrows<HttpClientResponseException>(message) {
                ctx.getBean(Oauth2Api::class.java).refresh(registry, refreshToken).block()
            }
            assertOAuthError(refusal, status, error, message)
        }
    }

    /** The refresh grant for [refreshToken], as [registry]'s client with its credentials in the body. */
    private fun Oauth2Api.refresh(registry: InteractiveFlowRegistry, refreshToken: String) = getTokens(
        grantType = GetTokensRequestGrantType.REFRESH_TOKEN,
        refreshToken = refreshToken,
        clientId = registry.clientId(),
        clientSecret = registry.clientSecret(),
    )

    /**
     * Introspects [token] through the generated client, as [registry]'s own client, which has to be a confidential
     * one. Whether the token is active is read off `active`, which RFC 7662 makes the only member an inactive
     * response carries.
     */
    protected fun introspect(
        sympauthy: SympauthyContainer,
        token: String,
        registry: InteractiveFlowRegistry,
    ): IntrospectionResource = withApiClient(sympauthy) { ctx ->
        ctx.getBean(Oauth2Api::class.java)
            .introspectToken(token = token, clientId = registry.clientId(), clientSecret = requireSecret(registry))
            .block()
    } ?: error("introspection answered an empty body")

    /**
     * The members introspecting [token] as [registry]'s client answers, read off the raw body: the generated model
     * holds the members RFC 7662 defines and drops the claims published beside them.
     */
    protected fun introspectedMembers(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        token: String,
    ): Map<String, Any> {
        val response = httpPostForm(
            checkNotNull(discovery(sympauthy).introspectionEndpoint) {
                "the deployment publishes no introspection endpoint"
            },
            mapOf("token" to token),
            basicAuth(registry),
        )
        assertEquals(200, response.statusCode(), "introspection should answer, body=${response.body()}")
        return JSONObjectUtils.parse(response.body())
    }

    /**
     * Revokes [token] through the generated client, as [registry]'s own client sending its secret in the body, or
     * its `client_id` alone when it is a public one. A refusal throws; RFC 7009 answers every other outcome alike,
     * so there is nothing to read off the response.
     */
    protected fun revoke(sympauthy: SympauthyContainer, token: String, registry: InteractiveFlowRegistry) {
        withApiClient(sympauthy) { ctx ->
            ctx.getBean(Oauth2Api::class.java)
                .revokeToken(token = token, clientId = registry.clientId(), clientSecret = registry.clientSecret())
                .block()
        }
    }

    private val discoveryDocuments = ConcurrentHashMap<String, OpenIdConfigurationResource>()

    private val publicKeySets = ConcurrentHashMap<String, JWKSource<SecurityContext>>()

    companion object {

        /**
         * The address a scenario signs its person up with, where the address itself proves nothing. Named
         * apart from the `EMAIL` several scenarios declare for an address they do prove something about,
         * so that deleting one of those does not silently move its sign-up onto this one.
         */
        const val DEFAULT_EMAIL = "ada@example.com"

        /**
         * The password a scenario signs its person up with, as long as the minimum the shipped `default`
         * environment holds a password to.
         */
        const val DEFAULT_PASSWORD = "Str0ngP@ssw0rd!"

        /** The secret every confidential client a scenario declares authenticates with. */
        const val CLIENT_SECRET = "client-secret-value"

        /** The admin client of [withAdminAndApp], and the address its administrator signs up with. */
        const val ADMIN_CLIENT_ID = "admin-console"
        const val ADMIN_EMAIL = "admin@example.com"

        /** The confidential client of [withAdminAndApp] a person signs in through, and the flow it owns. */
        const val APP_CLIENT_ID = "app"
        const val APP_FLOW_ID = "app-flow"

        /** Where in the container [withBrandedContainer] copies [SVG] to, for a deployment to name as a file. */
        const val LOGO_PATH = "/branding/logo.svg"

        /**
         * The name a scenario has a person give where the claims step asks for one, and the name itself proves
         * nothing.
         */
        const val DEFAULT_NAME = "Ada Lovelace"

        /** The `state` [authorizeUrl] sends, which the server echoes back on the redirect it ends at. */
        const val CLIENT_STATE = "integration-test-state"

        /** The URL a client registers to have a person sent back to once signed out. */
        const val SIGNED_OUT_URI = "https://app.example.com/signed-out"

        /** The door of a claim the person consented to the `profile` scope for. */
        const val CONSENTED_TO_PROFILE = """SCOPE_IS_CONSENTED("profile")"""

        /**
         * The scopes a scenario asks for to be issued a refresh token beside its id token, OpenID Connect Core
         * §11.
         */
        val REFRESHABLE_SCOPES: List<String> = listOf("openid", "offline_access")

        /** The scopes a scenario asks for to have the claims of `profile` collected and published. */
        val PROFILE_SCOPES: List<String> = listOf("openid", "profile")

        /** The scopes a scenario asks for to have the `email` scope consented to. */
        val EMAIL_SCOPES: List<String> = listOf("openid", "email")

        /** A deployment issuing refresh tokens, to a client asking for [REFRESHABLE_SCOPES]. */
        val REFRESH_ENABLED: Map<String, Any> = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to true)))

        /** A deployment whose `default` audience consents the scopes its first-party clients ask without a page. */
        val FIRST_PARTY_CONSENT_AUTOMATIC: Map<String, Any> =
            mapOf("audiences" to mapOf("default" to mapOf("first-party-consent" to "automatic")))

        /** A deployment whose `default` audience asks a person on the consent page for its first-party clients. */
        val FIRST_PARTY_CONSENT_PROMPTED: Map<String, Any> =
            mapOf("audiences" to mapOf("default" to mapOf("first-party-consent" to "prompted")))

        /**
         * A deployment whose configuration is otherwise whole, so that `/health` says what the server's dependencies
         * did rather than the admin it was left without.
         */
        val ADMIN_TURNED_OFF: Map<String, Any> = mapOf(
            "admin" to mapOf("enabled" to false, "integrated-ui" to false, "audience" to "none"),
        )

        /**
         * A deployment nobody reaches over TLS: the container is reached at `http://localhost`, which is its root and
         * its issuer.
         */
        val TLS_ENDS_NOWHERE: Map<String, Any> = mapOf("server" to mapOf("ssl" to mapOf("termination" to "none")))

        /** The media type of a JSON Web Key Set, RFC 7517 §8.5. */
        private const val JWK_SET_MEDIA_TYPE = "application/jwk-set+json"
    }
}

/**
 * Opens what each of these builds, in order and each inside the `use` of the ones before it, runs [block] with them
 * all, and closes them in reverse order: one that fails to open closes those already open.
 */
private fun <T : AutoCloseable, R> List<() -> T>.openAll(opened: List<T> = emptyList(), block: (List<T>) -> R): R =
    if (opened.size == size) block(opened) else this[opened.size]().use { openAll(opened + it, block) }
