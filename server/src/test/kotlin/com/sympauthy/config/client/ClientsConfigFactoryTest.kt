package com.sympauthy.config.client

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.AuthorizationWebhookOnFailure
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.flow.AuthorizationFlow
import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.receiver.Callback
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverAuthorization
import com.sympauthy.business.receiver.ReceiverBackchannelLogout
import com.sympauthy.business.receiver.ReceiverSharedSignals
import com.sympauthy.business.scope.BuiltInGrantableScopeId
import com.sympauthy.business.scope.ClientScope
import com.sympauthy.business.scope.ConsentableUserScope
import com.sympauthy.business.scope.DisabledScope
import com.sympauthy.business.scope.EnabledScope
import com.sympauthy.business.scope.GrantableUserScope
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigTemplateResolver
import com.sympauthy.config.audience.EnabledAudiencesConfig
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.flow.EnabledAuthorizationFlowsConfig
import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.config.scope.EnabledScopesConfig
import com.sympauthy.config.urls.EnabledUrlsConfig
import io.mockk.coEvery
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class ClientsConfigFactoryTest {

    @MockK(relaxed = true)
    lateinit var fieldParser: ClientConfigFieldParser

    @MockK(relaxed = true)
    lateinit var fieldValidator: ClientConfigFieldValidator

    private val parser = ConfigParser()

    private fun setUpFieldParser() {
        coEvery { fieldParser.parseOnFailure(any(), any(), any()) } returns null
    }

    /**
     * Makes the validator pass the parsed grant types through.
     *
     * Only a client that gets as far as being validated reaches it: one whose template could not be
     * resolved is refused before that.
     */
    private fun passGrantTypesThrough() {
        coEvery { fieldValidator.validateGrantTypes(any(), any(), any()) } answers { thirdArg() }
    }

    private fun clientProperties(
        id: String,
        template: String? = null,
        displayName: String? = null,
        kind: String? = "first-party",
        public: String? = null,
        secret: String? = null,
        allowedGrantTypes: List<String>? = null,
        allowedRedirectUris: List<String>? = null,
        returnUri: String? = null,
        allowedPostLogoutRedirectUris: List<String>? = null,
        allowedScopes: List<String>? = null,
        defaultScopes: List<String>? = null
    ): ClientConfigurationProperties {
        return ClientConfigurationProperties(id).apply {
            this.template = template
            this.displayName = displayName
            this.kind = kind
            this.public = public
            this.secret = secret
            this.allowedGrantTypes = allowedGrantTypes
            this.allowedRedirectUris = allowedRedirectUris
            this.returnUri = returnUri
            this.allowedPostLogoutRedirectUris = allowedPostLogoutRedirectUris
            this.allowedScopes = allowedScopes
            this.defaultScopes = defaultScopes
        }
    }

    private val testAudience = Audience(
        id = "test-audience",
        tokenAudience = "test-audience",
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )

    private fun clientTemplate(
        id: String,
        audience: String? = "test-audience",
        public: Boolean? = null,
        allowedGrantTypes: Set<GrantType>? = null,
        authorizationFlow: AuthorizationFlow? = null,
        allowedRedirectUris: List<String>? = null,
        returnUri: String? = null,
        allowedReturnUris: List<String>? = null,
        allowedPostLogoutRedirectUris: List<String>? = null,
        allowedScopes: Set<EnabledScope>? = null,
        defaultScopes: List<EnabledScope>? = null,
        receivers: List<Receiver>? = null,
        authorizationWebhookOnFailure: AuthorizationWebhookOnFailure? = null
    ): ClientTemplate {
        return ClientTemplate(
            id = id,
            audienceId = audience,
            public = public,
            allowedGrantTypes = allowedGrantTypes,
            authorizationFlow = authorizationFlow,
            allowedRedirectUris = allowedRedirectUris,
            returnUri = returnUri,
            allowedReturnUris = allowedReturnUris,
            allowedPostLogoutRedirectUris = allowedPostLogoutRedirectUris,
            allowedScopes = allowedScopes,
            defaultScopes = defaultScopes,
            receivers = receivers,
            authorizationWebhookOnFailure = authorizationWebhookOnFailure
        )
    }

    private fun factory(vararg templates: ClientTemplate, audience: Audience = testAudience): ClientsConfigFactory {
        setUpFieldParser()
        val templatesConfig = EnabledClientTemplatesConfig(templates.associateBy { it.id })
        val templatesFlow = flowOf<ClientTemplatesConfig>(templatesConfig)
        val audiencesConfig = EnabledAudiencesConfig(listOf(audience))
        return ClientsConfigFactory(
            ClientsConfigParser(parser, fieldParser),
            ClientsConfigValidator(fieldValidator),
            templatesFlow,
            audiencesConfig,
            EnabledScopesConfig(emptyList()),
            EnabledAuthorizationFlowsConfig(mockk<InteractiveFlow>(relaxed = true), emptyList()),
            EnabledUrlsConfig(root = URI.create("https://auth.example.com")),
            EnabledReceiversConfig(emptyList())
        )
    }

    /**
     * A factory resolving a client's scopes against [scopes] for real, which the other tests double
     * out. It is what decides whether a client may name a scope the deployment turned off.
     */
    private fun factoryServing(scopes: List<Scope>, vararg templates: ClientTemplate): ClientsConfigFactory {
        setUpFieldParser()
        val templatesConfig = EnabledClientTemplatesConfig(templates.associateBy { it.id })
        return ClientsConfigFactory(
            ClientsConfigParser(parser, fieldParser),
            ClientsConfigValidator(ClientConfigFieldValidator()),
            flowOf<ClientTemplatesConfig>(templatesConfig),
            EnabledAudiencesConfig(listOf(testAudience)),
            EnabledScopesConfig(scopes),
            EnabledAuthorizationFlowsConfig(mockk<InteractiveFlow>(relaxed = true), emptyList()),
            EnabledUrlsConfig(root = URI.create("https://auth.example.com")),
            EnabledReceiversConfig(emptyList())
        )
    }

    /**
     * A factory resolving a client's receivers and its `on-failure` against [receivers] for real, every other field
     * of a client being given by its template.
     */
    private fun factoryReferencing(receivers: List<Receiver>, vararg templates: ClientTemplate): ClientsConfigFactory {
        return ClientsConfigFactory(
            ClientsConfigParser(parser, ClientConfigFieldParser(parser, ConfigTemplateResolver())),
            ClientsConfigValidator(ClientConfigFieldValidator()),
            flowOf<ClientTemplatesConfig>(EnabledClientTemplatesConfig(templates.associateBy { it.id })),
            EnabledAudiencesConfig(listOf(testAudience)),
            EnabledScopesConfig(emptyList()),
            EnabledAuthorizationFlowsConfig(mockk<InteractiveFlow>(relaxed = true), emptyList()),
            EnabledUrlsConfig(root = URI.create("https://auth.example.com")),
            EnabledReceiversConfig(receivers)
        )
    }

    private fun receiver(id: String, vararg callbacks: Callback = arrayOf(Callback.AUTHORIZATION)) = Receiver(
        id = id,
        authorization = ReceiverAuthorization(
            url = URI.create("https://$id.example.com/authorization"),
            secret = "$id-secret"
        ).takeIf { Callback.AUTHORIZATION in callbacks },
        backchannelLogout = ReceiverBackchannelLogout(
            uri = URI.create("https://$id.example.com/backchannel-logout")
        ).takeIf { Callback.BACKCHANNEL_LOGOUT in callbacks },
        sharedSignals = ReceiverSharedSignals(
            endpoint = URI.create("https://$id.example.com/ssf/events"),
            authorizationHeader = null,
            events = SecurityEventType.subscribableTypes.toSet()
        ).takeIf { Callback.SHARED_SIGNALS in callbacks }
    )

    private fun apps(
        receivers: List<Receiver>? = null,
        onFailure: AuthorizationWebhookOnFailure? = null
    ) = clientTemplate(
        id = "default",
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        allowedRedirectUris = listOf("https://example.com/callback"),
        receivers = receivers,
        authorizationWebhookOnFailure = onFailure
    )

    private fun clientReferencing(id: String, receivers: List<String>?, onFailure: String? = null) =
        clientProperties(id = id, secret = "secret").apply {
            this.receivers = receivers
            this.authorizationWebhook = onFailure?.let {
                object : ClientConfigurationProperties.AuthorizationWebhookConfig {
                    override val onFailure = it
                }
            }
        }

    private fun webTemplate(authorizationFlow: AuthorizationFlow? = null) = clientTemplate(
        id = "default",
        allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
        allowedRedirectUris = listOf("https://example.com/callback"),
        authorizationFlow = authorizationFlow
    )

    private fun flowWithoutConsentPage() = InteractiveFlow(
        id = "no-consent",
        signInUri = URI.create("https://flow.example.com/sign-in"),
        collectClaimsUri = URI.create("https://flow.example.com/claims"),
        validateClaimsUri = URI.create("https://flow.example.com/claims/validate"),
        errorUri = URI.create("https://flow.example.com/error")
    )

    private fun errorsOf(result: ClientsConfig) = assertInstanceOf(DisabledClientsConfig::class.java, result)
        .configurationErrors!!
        .map { (it as ConfigurationException).key to it.messageId }

    @Test
    fun `provideClients - Send the authorization callback of both clients sharing a receiver to it`() = runTest {
        val backend = receiver("backend")
        val factory = factoryReferencing(listOf(backend), apps())

        val result = factory.provideClients(
            listOf(clientReferencing("app-a", listOf("backend")), clientReferencing("app-b", listOf("backend")))
        ).first()

        val clients = assertInstanceOf(EnabledClientsConfig::class.java, result).clients
        clients.forEach { client ->
            assertEquals(listOf(backend), client.receivers)
            assertEquals(backend, client.authorizationWebhookReceiver)
            assertEquals(AuthorizationWebhookOnFailure.DENY_ALL, client.authorizationWebhookOnFailure)
        }
    }

    @Test
    fun `provideClients - Give a client writing no list the receivers and the policy of its template`() = runTest {
        val backend = receiver("backend")
        val factory = factoryReferencing(
            listOf(backend), apps(listOf(backend), AuthorizationWebhookOnFailure.FALLBACK_TO_RULES)
        )

        val result = factory.provideClients(listOf(clientReferencing("app-c", null))).first()

        val client = assertInstanceOf(EnabledClientsConfig::class.java, result).clients.single()
        assertEquals(backend, client.authorizationWebhookReceiver)
        assertEquals(AuthorizationWebhookOnFailure.FALLBACK_TO_RULES, client.authorizationWebhookOnFailure)
    }

    @Test
    fun `provideClients - Replace the list of a template by the one of its client`() = runTest {
        val backend = receiver("backend")
        val other = receiver("other")
        val factory = factoryReferencing(listOf(backend, other), apps(listOf(backend)))

        val result = factory.provideClients(
            listOf(clientReferencing("app-c", null), clientReferencing("app-d", listOf("other")))
        ).first()

        val clients = assertInstanceOf(EnabledClientsConfig::class.java, result).clients.associateBy { it.id }
        assertEquals(listOf(other), clients.getValue("app-d").receivers)
        assertEquals(other, clients.getValue("app-d").authorizationWebhookReceiver)
    }

    @Test
    fun `provideClients - Reference none for a client writing an empty list, and let it inherit a policy`() = runTest {
        val backend = receiver("backend")
        val factory = factoryReferencing(
            listOf(backend), apps(listOf(backend), AuthorizationWebhookOnFailure.FALLBACK_TO_RULES)
        )

        val result = factory.provideClients(
            listOf(clientReferencing("app-c", null), clientReferencing("app-e", emptyList()))
        ).first()

        val clients = assertInstanceOf(EnabledClientsConfig::class.java, result).clients.associateBy { it.id }
        assertEquals(emptyList<Receiver>(), clients.getValue("app-e").receivers)
        assertNull(clients.getValue("app-e").authorizationWebhookReceiver)
    }

    @Test
    fun `provideClients - Refuse a client referencing an undeclared or repeated receiver`() = runTest {
        val factory = factoryReferencing(listOf(receiver("backend")), apps())

        val result = factory.provideClients(
            listOf(clientReferencing("app-a", listOf("backend", "nowhere", "backend")))
        ).first()

        assertEquals(
            listOf(
                "clients.app-a.receivers[1]" to "config.client.receiver.not_found",
                "clients.app-a.receivers[2]" to "config.client.receivers.duplicate"
            ),
            errorsOf(result)
        )
    }

    @Test
    fun `provideClients - Refuse a client referencing two receivers of the authorization callback`() = runTest {
        val factory = factoryReferencing(listOf(receiver("backend"), receiver("other")), apps())

        val result = factory.provideClients(listOf(clientReferencing("app-a", listOf("backend", "other")))).first()

        assertEquals(
            listOf("clients.app-a.receivers" to "config.client.receivers.authorization_declared_twice"),
            errorsOf(result)
        )
    }

    @Test
    fun `provideClients - Refuse a client referencing two receivers of the shared-signals callback`() = runTest {
        val factory = factoryReferencing(
            listOf(receiver("risk", Callback.SHARED_SIGNALS), receiver("other", Callback.SHARED_SIGNALS)),
            apps()
        )

        val result = factory.provideClients(listOf(clientReferencing("app-a", listOf("risk", "other")))).first()

        assertEquals(
            listOf("clients.app-a.receivers" to "config.client.receivers.shared_signals_declared_twice"),
            errorsOf(result)
        )
    }

    @Test
    fun `provideClients - Stream sent session-revoked while no client referencing it opens a session is refused`() =
        runTest {
            val factory = factoryReferencing(listOf(receiver("risk", Callback.SHARED_SIGNALS)), apps())
            val machine = clientReferencing("machine", listOf("risk")).apply {
                allowedGrantTypes = listOf("client_credentials")
            }

            val refused = factory.provideClients(listOf(machine)).first()

            assertEquals(
                listOf("receivers.risk.shared-signals.events" to "config.receiver.shared_signals.events.unreachable"),
                errorsOf(refused)
            )

            val accepted = factory.provideClients(listOf(machine, clientReferencing("app-a", listOf("risk")))).first()

            assertInstanceOf(EnabledClientsConfig::class.java, accepted)
        }

    @Test
    fun `provideClients - Refuse a client writing a policy no receiver of its follows`() = runTest {
        val factory = factoryReferencing(listOf(receiver("backend")), apps())

        val result = factory.provideClients(
            listOf(
                clientReferencing("app-a", listOf("backend")),
                clientReferencing("app-e", emptyList(), onFailure = "fallback-to-rules")
            )
        ).first()

        assertEquals(
            listOf(
                "clients.app-e.webhooks.authorization.on-failure" to
                    "config.client.webhooks.authorization.on_failure.unnecessary"
            ),
            errorsOf(result)
        )
    }

    @Test
    fun `provideClients - Refuse a client naming a nonexistent template for that alone, not for what it inherits`() =
        runTest {
            val factory = factoryReferencing(listOf(receiver("backend")), apps())

            val result = factory.provideClients(
                listOf(
                    clientReferencing("app-a", null, onFailure = "fallback-to-rules").apply { template = "wbe" }
                )
            ).first()

            val messageIds = errorsOf(result).map { it.second }
            assertTrue("config.client.template.not_found" in messageIds)
            assertFalse("config.receiver.unreferenced" in messageIds)
            assertFalse("config.client.webhooks.authorization.on_failure.unnecessary" in messageIds)
        }

    @Test
    fun `provideClients - Refuse a receiver no client references`() = runTest {
        val factory = factoryReferencing(listOf(receiver("backend"), receiver("unused")), apps())

        val result = factory.provideClients(listOf(clientReferencing("app-a", listOf("backend")))).first()

        assertEquals(listOf("receivers.unused" to "config.receiver.unreferenced"), errorsOf(result))
    }

    @Test
    fun `provideClients - Let a client name a scope this deployment serves`() = runTest {
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(clientProperties(id = "my-app", secret = "secret", allowedScopes = listOf("my-scope")))

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        assertEquals(
            listOf("my-scope"),
            (result as EnabledClientsConfig).clients.first().allowedScopes?.map { it.scope }
        )
    }

    @Test
    fun `provideClients - Refuse a client naming a scope this deployment turned off`() = runTest {
        val factory = factoryServing(
            listOf(DisabledScope("my-scope", ScopeType.CONSENTABLE)),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(clientProperties(id = "my-app", secret = "secret", allowedScopes = listOf("my-scope")))

        val result = factory.provideClients(clients).first()

        val error = assertInstanceOf(DisabledClientsConfig::class.java, result).configurationErrors!!.first()
        assertTrue(error.message!!.contains("config.client.scope.invalid"))
    }

    @Test
    fun `provideClients - Let a client default to a scope it is allowed`() = runTest {
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), ConsentableUserScope("other-scope")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf("my-scope", "other-scope"),
                defaultScopes = listOf("my-scope")
            )
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        assertEquals(
            listOf("my-scope"),
            (result as EnabledClientsConfig).clients.first().defaultScopes?.map { it.scope }
        )
    }

    @Test
    fun `provideClients - Refuse a client defaulting to a scope outside its allowed scopes`() = runTest {
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), ConsentableUserScope("other-scope")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf("my-scope"),
                defaultScopes = listOf("other-scope")
            )
        )

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().first()
        assertEquals("config.client.default_scopes.not_allowed", error.messageId)
        assertEquals("clients.my-app.default-scopes[0]", error.key)
        assertEquals("other-scope", error.values["scope"])
        assertEquals("clients.my-app.default-scopes", error.values["defaultScopesKey"])
        assertEquals("clients.my-app.allowed-scopes", error.values["allowedScopesKey"])
    }

    @Test
    fun `provideClients - Refuse a client defaulting to a template scope outside its allowed scopes`() = runTest {
        val inherited = ConsentableUserScope("other-scope")
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), inherited),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                defaultScopes = listOf(inherited)
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret", allowedScopes = listOf("my-scope"))
        )

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().first()
        assertEquals("config.client.default_scopes.not_allowed", error.messageId)
        assertEquals("clients.my-app.default-scopes", error.key)
        assertEquals("templates.clients.default.default-scopes", error.values["defaultScopesKey"])
        assertEquals("clients.my-app.allowed-scopes", error.values["allowedScopesKey"])
    }

    @Test
    fun `provideClients - Refuse a client defaulting to a scope its template does not allow`() = runTest {
        val allowed = ConsentableUserScope("my-scope")
        val factory = factoryServing(
            listOf(allowed, ConsentableUserScope("other-scope")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                allowedScopes = setOf(allowed)
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret", defaultScopes = listOf("other-scope"))
        )

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().first()
        assertEquals("config.client.default_scopes.not_allowed", error.messageId)
        assertEquals("clients.my-app.default-scopes", error.values["defaultScopesKey"])
        assertEquals("templates.clients.default.allowed-scopes", error.values["allowedScopesKey"])
    }

    @Test
    fun `provideClients - Report no disallowed default for a scope the list lost to an error`() = runTest {
        val inherited = ConsentableUserScope("other-scope")
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), DisabledScope("other-scope", ScopeType.CONSENTABLE)),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                defaultScopes = listOf(inherited)
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf("my-scope", "other-scope")
            )
        )

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val errors = config.configurationErrors!!.filterIsInstance<ConfigurationException>()
        assertEquals(listOf("config.client.scope.invalid"), errors.map { it.messageId })
    }

    @Test
    fun `provideClients - Let a client inherit a scope of its own audience`() = runTest {
        val inherited = ConsentableUserScope("my-scope", audienceId = "test-audience")
        val factory = factoryServing(
            listOf(inherited),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                allowedScopes = setOf(inherited),
                defaultScopes = listOf(inherited)
            )
        )
        val clients = listOf(clientProperties(id = "my-app", secret = "secret"))

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        assertEquals(
            listOf("my-scope"),
            (result as EnabledClientsConfig).clients.first().defaultScopes?.map { it.scope }
        )
    }

    @Test
    fun `provideClients - Refuse a client defaulting to a template scope of another audience`() = runTest {
        val inherited = ConsentableUserScope("admin-scope", audienceId = "admin")
        val factory = factoryServing(
            listOf(inherited),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                defaultScopes = listOf(inherited, inherited)
            )
        )
        val clients = listOf(clientProperties(id = "my-app", secret = "secret"))

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().single()
        assertEquals("config.client.scope.inherited_audience_mismatch", error.messageId)
        assertEquals("clients.my-app.default-scopes", error.key)
        assertEquals("admin-scope", error.values["scope"])
        assertEquals("templates.clients.default.default-scopes", error.values["scopesKey"])
        assertEquals("admin", error.values["scopeAudience"])
        assertEquals("test-audience", error.values["clientAudience"])
    }

    @Test
    fun `provideClients - Refuse a client allowed a template scope of another audience`() = runTest {
        val inherited = ConsentableUserScope("admin-scope", audienceId = "admin")
        val factory = factoryServing(
            listOf(inherited),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback"),
                allowedScopes = setOf(inherited)
            )
        )
        val clients = listOf(clientProperties(id = "my-app", secret = "secret"))

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().single()
        assertEquals("config.client.scope.inherited_audience_mismatch", error.messageId)
        assertEquals("clients.my-app.allowed-scopes", error.key)
        assertEquals("templates.clients.default.allowed-scopes", error.values["scopesKey"])
    }

    @Test
    fun `provideClients - Refuse a client defaulting to a client scope it is allowed`() = runTest {
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), ClientScope("users:claims:read")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE, GrantType.CLIENT_CREDENTIALS),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf("my-scope", "users:claims:read"),
                defaultScopes = listOf("my-scope", "users:claims:read")
            )
        )

        val result = factory.provideClients(clients).first()

        val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
        val errors = config.configurationErrors!!.filterIsInstance<ConfigurationException>()
        assertEquals(listOf("config.client.default_scopes.not_user_scope"), errors.map { it.messageId })
        assertEquals(listOf("clients.my-app.default-scopes[1]"), errors.map { it.key })
    }

    @Test
    fun `provideClients - Let a client allowed every scope default to any of them`() = runTest {
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope")),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret", defaultScopes = listOf("my-scope"))
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        val client = (result as EnabledClientsConfig).clients.first()
        assertNull(client.allowedScopes)
        assertEquals(listOf("my-scope"), client.defaultScopes?.map { it.scope })
    }

    @Test
    fun `provideClients - Let a client allowed the refresh_token grant name offline_access`() = runTest {
        val offlineAccess = GrantableUserScope(BuiltInGrantableScopeId.OFFLINE_ACCESS, publishedIn = emptySet())
        val factory = factoryServing(
            listOf(offlineAccess),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE, GrantType.REFRESH_TOKEN),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf(BuiltInGrantableScopeId.OFFLINE_ACCESS),
                defaultScopes = listOf(BuiltInGrantableScopeId.OFFLINE_ACCESS)
            )
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
    }

    @Test
    fun `provideClients - Refuse offline_access named by a client not allowed the refresh_token grant`() = runTest {
        val offlineAccess = GrantableUserScope(BuiltInGrantableScopeId.OFFLINE_ACCESS, publishedIn = emptySet())
        val factory = factoryServing(
            listOf(ConsentableUserScope("my-scope"), offlineAccess),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedScopes = listOf("my-scope", BuiltInGrantableScopeId.OFFLINE_ACCESS),
                defaultScopes = listOf(BuiltInGrantableScopeId.OFFLINE_ACCESS)
            )
        )

        val result = factory.provideClients(clients).first()

        val errors = assertInstanceOf(DisabledClientsConfig::class.java, result).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertEquals(
            listOf(
                "clients.my-app.allowed-scopes[1]" to "clients.my-app.allowed-scopes",
                "clients.my-app.default-scopes[0]" to "clients.my-app.default-scopes"
            ),
            errors.map { it.key to it.values["scopesKey"] }
        )
        errors.forEach {
            assertEquals("config.client.scope.offline_access_requires_refresh_token", it.messageId)
        }
    }

    @Test
    fun `provideClients - Refuse offline_access inherited by a client not allowed the refresh_token grant`() = runTest {
        val offlineAccess = GrantableUserScope(BuiltInGrantableScopeId.OFFLINE_ACCESS, publishedIn = emptySet())
        val factory = factoryServing(
            listOf(offlineAccess),
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE, GrantType.REFRESH_TOKEN),
                allowedRedirectUris = listOf("https://example.com/callback"),
                defaultScopes = listOf(offlineAccess)
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret", allowedGrantTypes = listOf("authorization_code"))
        )
        coEvery { fieldParser.parseGrantTypes(any(), any(), any()) } returns setOf(GrantType.AUTHORIZATION_CODE)

        val result = factory.provideClients(clients).first()

        val error = assertInstanceOf(DisabledClientsConfig::class.java, result).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
            .single()
        assertEquals("config.client.scope.offline_access_requires_refresh_token", error.messageId)
        assertEquals("clients.my-app.default-scopes", error.key)
        assertEquals("templates.clients.default.default-scopes", error.values["scopesKey"])
    }

    @Test
    fun `provideClients - Inherit the grant types of the default template`() = runTest {
        val grantTypes = setOf(GrantType.AUTHORIZATION_CODE)
        val redirectUris = listOf("https://example.com/callback")

        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = grantTypes,
                allowedRedirectUris = redirectUris
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        val config = result as EnabledClientsConfig
        val client = config.clients.first()
        assertEquals(grantTypes, client.allowedGrantTypes)
    }

    @Test
    fun `provideClients - Override the default template with a client property`() = runTest {
        val templateGrantTypes = setOf(GrantType.AUTHORIZATION_CODE)
        val clientGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS)
        val redirectUris = listOf("https://example.com/callback")

        coEvery { fieldParser.parseGrantTypes(any(), any(), any()) } returns clientGrantTypes
        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = templateGrantTypes,
                allowedRedirectUris = redirectUris
            )
        )
        val clients = listOf(
            clientProperties(
                id = "my-app",
                secret = "secret",
                allowedGrantTypes = listOf("client_credentials")
            )
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        val config = result as EnabledClientsConfig
        val client = config.clients.first()
        assertEquals(clientGrantTypes, client.allowedGrantTypes)
    }

    @Test
    fun `provideClients - Use the template a client names instead of the default one`() = runTest {
        val defaultFlow = mockk<AuthorizationFlow>()
        val customFlow = mockk<AuthorizationFlow>()
        val grantTypes = setOf(GrantType.CLIENT_CREDENTIALS)

        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(id = "default", authorizationFlow = defaultFlow, allowedGrantTypes = grantTypes),
            clientTemplate(id = "custom", authorizationFlow = customFlow, allowedGrantTypes = grantTypes)
        )
        val clients = listOf(
            clientProperties(id = "my-app", template = "custom", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        val config = result as EnabledClientsConfig
        val client = config.clients.first()
        assertSame(customFlow, client.authorizationFlow)
    }

    @Test
    fun `provideClients - Inherit the return URIs of a client's template`() = runTest {
        passGrantTypesThrough()
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS),
                returnUri = "https://app.example.com/account",
                allowedReturnUris = listOf("myapp://account")
            )
        )

        val result = factory.provideClients(listOf(clientProperties(id = "my-app", secret = "secret"))).first()

        val client = (result as EnabledClientsConfig).clients.single()
        assertEquals("https://app.example.com/account", client.returnUri)
        assertEquals(listOf("myapp://account"), client.allowedReturnUris)
    }

    @Test
    fun `provideClients - Inherit the post-logout redirect URIs of a client's template`() = runTest {
        passGrantTypesThrough()
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://app.example.com/callback"),
                allowedPostLogoutRedirectUris = listOf("https://app.example.com/signed-out")
            )
        )

        val result = factory.provideClients(listOf(clientProperties(id = "my-app", secret = "secret"))).first()

        val client = (result as EnabledClientsConfig).clients.single()
        assertEquals(listOf("https://app.example.com/signed-out"), client.allowedPostLogoutRedirectUris)
    }

    @Test
    fun `provideClients - Refuse a client without authorization_code writing post-logout redirect URIs`() =
        runTest {
            passGrantTypesThrough()
            val factory = factory(
                clientTemplate(id = "default", allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS))
            )
            val clients = listOf(
                clientProperties(
                    id = "my-app",
                    secret = "secret",
                    allowedPostLogoutRedirectUris = listOf("https://app.example.com/signed-out")
                )
            )

            val result = factory.provideClients(clients).first()

            val config = assertInstanceOf(DisabledClientsConfig::class.java, result)
            val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().single()
            assertEquals("config.client.allowed_post_logout_redirect_uris.unnecessary", error.messageId)
            assertEquals("clients.my-app.allowed-post-logout-redirect-uris", error.key)
        }

    @Test
    fun `provideClients - Inherit no post-logout redirect URIs for a client without authorization_code`() = runTest {
        passGrantTypesThrough()
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS),
                allowedPostLogoutRedirectUris = listOf("https://app.example.com/signed-out")
            )
        )

        val result = factory.provideClients(listOf(clientProperties(id = "my-app", secret = "secret"))).first()

        val client = (result as EnabledClientsConfig).clients.single()
        assertEquals(emptyList<String>(), client.allowedPostLogoutRedirectUris)
    }

    @Test
    fun `provideClients - Replace the return URI of a template by the one of its client`() = runTest {
        passGrantTypesThrough()
        coEvery { fieldParser.parseUri(any(), any(), any(), any(), any()) } answers { arg(3) }
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS),
                returnUri = "https://app.example.com/account"
            )
        )
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret", returnUri = "https://other.example.com/account")
        )

        val result = factory.provideClients(clients).first()

        val client = (result as EnabledClientsConfig).clients.single()
        assertEquals("https://other.example.com/account", client.returnUri)
    }

    @Test
    fun `provideClients - Name a client by the display name it declares`() = runTest {
        passGrantTypesThrough()
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(
            clientProperties(id = "billing-web", displayName = "Billing portal", secret = "secret"),
            clientProperties(id = "backend", secret = "secret")
        )

        val result = factory.provideClients(clients).first() as EnabledClientsConfig

        assertEquals(listOf("Billing portal", null), result.clients.map { it.displayName })
    }

    @Test
    fun `provideClients - Read whether a client is first-party or third-party`() = runTest {
        passGrantTypesThrough()
        val factory = factory(webTemplate())
        val clients = listOf(
            clientProperties(id = "own-app", secret = "secret"),
            clientProperties(id = "partner-app", kind = "third-party", secret = "secret")
        )

        val result = assertInstanceOf(EnabledClientsConfig::class.java, factory.provideClients(clients).first())

        assertEquals(
            listOf(ClientKind.FIRST_PARTY, ClientKind.THIRD_PARTY),
            result.clients.map(Client::kind)
        )
    }

    @Test
    fun `provideClients - Refuse a client stating no kind`() = runTest {
        passGrantTypesThrough()
        val factory = factory(webTemplate())
        val clients = listOf(clientProperties(id = "partner-app", kind = null, secret = "secret"))

        val result = factory.provideClients(clients).first()

        assertEquals(listOf("clients.partner-app.kind" to "config.missing"), errorsOf(result))
    }

    @Test
    fun `provideClients - Refuse a client stating a kind this server does not know`() = runTest {
        passGrantTypesThrough()
        val factory = factory(webTemplate())
        val clients = listOf(clientProperties(id = "partner-app", kind = "partner", secret = "secret"))

        val result = factory.provideClients(clients).first()

        assertEquals(listOf("clients.partner-app.kind" to "config.invalid_enum_value"), errorsOf(result))
    }

    @Test
    fun `provideClients - Refuse once a flow declaring no consent page and serving a third-party client`() = runTest {
        passGrantTypesThrough()
        val factory = factory(webTemplate(authorizationFlow = flowWithoutConsentPage()))
        val clients = listOf(
            clientProperties(id = "partner-app", kind = "third-party", secret = "secret"),
            clientProperties(id = "other-partner-app", kind = "third-party", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertEquals(listOf("flows.no-consent.consent" to "config.flow.consent.missing"), errorsOf(result))
    }

    @Test
    fun `provideClients - Hold a third-party client of a template naming no flow to the default template flow`() =
        runTest {
            passGrantTypesThrough()
            val factory = factory(
                webTemplate(authorizationFlow = flowWithoutConsentPage()),
                clientTemplate(
                    id = "partners",
                    allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                    allowedRedirectUris = listOf("https://example.com/callback")
                )
            )
            val clients = listOf(
                clientProperties(id = "partner-app", template = "partners", kind = "third-party", secret = "secret")
            )

            val result = factory.provideClients(clients).first()

            assertEquals(listOf("flows.no-consent.consent" to "config.flow.consent.missing"), errorsOf(result))
        }

    @Test
    fun `provideClients - Let a flow declaring no consent page serve a client allowed no authorization_code`() =
        runTest {
            passGrantTypesThrough()
            val factory = factory(
                clientTemplate(
                    id = "default",
                    allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS),
                    authorizationFlow = flowWithoutConsentPage()
                )
            )
            val clients = listOf(clientProperties(id = "partner-backend", kind = "third-party", secret = "secret"))

            val result = factory.provideClients(clients).first()

            assertInstanceOf(EnabledClientsConfig::class.java, result)
        }

    @Test
    fun `provideClients - Refuse a flow declaring no consent page and serving a client of a prompted audience`() =
        runTest {
            passGrantTypesThrough()
            val factory = factory(
                webTemplate(authorizationFlow = flowWithoutConsentPage()),
                audience = testAudience.copy(firstPartyConsent = FirstPartyConsent.PROMPTED)
            )
            val clients = listOf(clientProperties(id = "own-app", secret = "secret"))

            val result = factory.provideClients(clients).first()

            assertEquals(listOf("flows.no-consent.consent" to "config.flow.consent.missing"), errorsOf(result))
        }

    @Test
    fun `provideClients - Let a flow with no consent page serve the first-party clients of an automatic audience`() =
        runTest {
            passGrantTypesThrough()
            val factory = factory(webTemplate(authorizationFlow = flowWithoutConsentPage()))
            val clients = listOf(clientProperties(id = "own-app", secret = "secret"))

            val result = factory.provideClients(clients).first()

            assertInstanceOf(EnabledClientsConfig::class.java, result)
        }

    @Test
    fun `provideClients - Refuse a client declaring a blank display name`() = runTest {
        passGrantTypesThrough()
        val factory = factory(
            clientTemplate(
                id = "default",
                allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
                allowedRedirectUris = listOf("https://example.com/callback")
            )
        )
        val clients = listOf(clientProperties(id = "billing-web", displayName = " ", secret = "secret"))

        val result = factory.provideClients(clients).first()

        assertInstanceOf(DisabledClientsConfig::class.java, result)
        val config = result as DisabledClientsConfig
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().single()
        assertEquals("clients.billing-web.display-name", error.key)
        assertEquals("config.empty", error.messageId)
    }

    @Test
    fun `provideClients - Refuse a client referencing the default template by name`() = runTest {
        val factory = factory(
            clientTemplate(id = "default", allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE))
        )
        val clients = listOf(
            clientProperties(id = "my-app", template = "default", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(DisabledClientsConfig::class.java, result)
        val config = result as DisabledClientsConfig
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().first()
        assertEquals("config.client.template.cannot_reference_default", error.messageId)
    }

    @Test
    fun `provideClients - Refuse a client referencing a nonexistent template`() = runTest {
        val factory = factory()
        val clients = listOf(
            clientProperties(id = "my-app", template = "nonexistent", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(DisabledClientsConfig::class.java, result)
        val config = result as DisabledClientsConfig
        val error = config.configurationErrors!!.filterIsInstance<ConfigurationException>().first()
        assertEquals("config.client.template.not_found", error.messageId)
    }

    @Test
    fun `provideClients - Require every field of a client without a template and no default`() = runTest {
        val factory = factory()
        val clients = listOf(
            clientProperties(id = "my-app", secret = "secret")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(DisabledClientsConfig::class.java, result)
    }

    @Test
    fun `provideClients - Inherit public from the default template`() = runTest {
        val grantTypes = setOf(GrantType.CLIENT_CREDENTIALS)

        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(id = "default", public = true, allowedGrantTypes = grantTypes)
        )
        val clients = listOf(
            clientProperties(id = "my-app")
        )

        val result = factory.provideClients(clients).first()

        assertInstanceOf(EnabledClientsConfig::class.java, result)
        val config = result as EnabledClientsConfig
        val client = config.clients.first()
        assertTrue(client.public)
        assertNull(client.secret)
    }

    @Test
    fun `provideClients - Refuse against its key a client public word that is not a boolean`() = runTest {
        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(id = "default", allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS))
        )
        val clients = listOf(clientProperties(id = "my-app", public = "maybe"))

        val result = factory.provideClients(clients).first()

        val errors = assertInstanceOf(DisabledClientsConfig::class.java, result).configurationErrors!!
            .filterIsInstance<ConfigurationException>()
        assertTrue(errors.any { it.messageId == "config.invalid_boolean" && it.key == "clients.my-app.public" })
    }

    @Test
    fun `provideClients - Read in a client public the words every boolean key reads`() = runTest {
        passGrantTypesThrough()

        val factory = factory(
            clientTemplate(id = "default", allowedGrantTypes = setOf(GrantType.CLIENT_CREDENTIALS))
        )
        val clients = listOf(clientProperties(id = "my-app", public = "t"))

        val result = factory.provideClients(clients).first()

        val client = assertInstanceOf(EnabledClientsConfig::class.java, result).clients.first()
        assertTrue(client.public)
    }
}
