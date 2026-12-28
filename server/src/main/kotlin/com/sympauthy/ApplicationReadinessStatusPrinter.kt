package com.sympauthy

import com.sympauthy.api.admin.AdminUiController.Companion.ADMIN_UI_ENDPOINT
import com.sympauthy.api.openapi.OpenApiController.Companion.OPENAPI_ENDPOINT
import com.sympauthy.api.openapi.SwaggerUiController.Companion.SWAGGER_UI_ENDPOINT
import com.sympauthy.business.claim.ClaimKind
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.flow.AuthorizationFlow.Companion.DEFAULT_WEB_AUTHORIZATION_FLOW_ENDPOINT
import com.sympauthy.business.provider.ProviderManager
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.business.scope.granting.ScopeGrantingRuleManager
import com.sympauthy.business.scope.isAdmin
import com.sympauthy.config.ConfigReadiness
import com.sympauthy.config.admin.AdminConfig
import com.sympauthy.config.admin.EnabledAdminConfig
import com.sympauthy.config.admin.orThrow
import com.sympauthy.config.audience.AudiencesConfig
import com.sympauthy.config.audience.orThrow
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.config.claim.ClaimTemplatesConfig
import com.sympauthy.config.claim.orNull
import com.sympauthy.config.claim.orThrow
import com.sympauthy.config.client.ClientTemplatesConfig
import com.sympauthy.config.client.orNull
import com.sympauthy.config.client.orThrow
import com.sympauthy.config.mfa.EnabledMfaConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.mfa.orThrow
import com.sympauthy.config.scope.ScopeTemplatesConfig
import com.sympauthy.config.scope.orNull
import com.sympauthy.config.scope.orThrow
import com.sympauthy.config.ssl.SslConfig
import com.sympauthy.config.ssl.TlsTermination
import com.sympauthy.config.urls.EnabledUrlsConfig
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getOrNull
import com.sympauthy.config.urls.getUri
import com.sympauthy.config.urls.orThrow
import com.sympauthy.platform.DEFAULT_ENVIRONMENT
import com.sympauthy.platform.getKeyAndLocalizedMessage
import com.sympauthy.platform.isDefaultActive
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.pluralize
import com.sympauthy.platform.server.ErrorMessages
import io.micronaut.context.MessageSource
import io.micronaut.context.env.Environment
import io.micronaut.context.event.ApplicationEventListener
import io.micronaut.core.order.Ordered
import io.micronaut.discovery.event.ServiceReadyEvent
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Print info messages in logs to inform the user about the state of the application and the content of its
 * configuration. Or print the error reported by the configurations if any has been detected.
 */
@Singleton
class ApplicationReadinessStatusPrinter(
    @Inject private val configReadiness: ConfigReadiness,
    @Inject private val claimManager: ClaimManager,
    @Inject private val clientManager: ClientManager,
    @Inject private val scopeManager: ScopeManager,
    @Inject private val scopeGrantingRuleManager: ScopeGrantingRuleManager,
    @Inject private val providerConfigManager: ProviderManager,
    @Inject private val uncheckedAudiencesConfig: AudiencesConfig,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val uncheckedMfaConfig: MfaConfig,
    @Inject private val uncheckedUrlsConfig: UrlsConfig,
    @Inject private val uncheckedSslConfig: SslConfig,
    @Inject private val claimTemplatesConfig: ClaimTemplatesConfig,
    @Inject private val scopeTemplatesConfig: ScopeTemplatesConfig,
    @Inject private val clientTemplatesConfig: kotlinx.coroutines.flow.Flow<ClientTemplatesConfig>,
    @Inject private val adminConfig: AdminConfig,
    @Inject private val environment: Environment,
    @param:ErrorMessages @Inject private val messageSource: MessageSource,
    @Inject @param:io.micronaut.context.annotation.Value(
        "\${micronaut.application.version}"
    ) private val version: String,
) : ApplicationEventListener<ServiceReadyEvent>, Ordered {

    private val logger = loggerForClass()

    /**
     * Runs before every other [ServiceReadyEvent] listener, as `docs/standards/config-layer-code-standard.md`
     * orders the listener reporting the verdict.
     *
     * Declared through the interface rather than `@Order`: the publisher sorts the listener *instances*
     * with `OrderUtil.COMPARATOR_ZERO`, which reads [Ordered] off an object and the annotation only off a
     * bean definition. The annotation here would be read by nothing.
     */
    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    override fun onApplicationEvent(event: ServiceReadyEvent) {
        runBlocking {
            launch {
                val configurationErrors = configReadiness.getConfigurationErrors()
                if (configurationErrors.isEmpty()) {
                    printReadyBanner()
                    printServingBanner()
                } else {
                    printErrorBanner(configurationErrors)
                }
            }
        }
    }

    private suspend fun printReadyBanner() {
        logger.info { "SympAuthy v$version is ready and has found the following elements in its configuration:" }
        val authConfig = uncheckedAuthConfig.orThrow()
        logger.info { "- Issuer: ${authConfig.issuer}" }
        val terminationLabel = when (uncheckedSslConfig.termination) {
            TlsTermination.SERVER -> "at the server"
            TlsTermination.PROXY -> "at a proxy"
            TlsTermination.NONE -> "nowhere"
        }
        logger.info { "- TLS ends $terminationLabel." }

        val byPasswordLabel = if (authConfig.byPassword.enabled) "enabled" else "disabled"
        logger.info { "- Authentication by password: $byPasswordLabel." }
        val enabledProviders = try {
            providerConfigManager.listEnabledProviders()
        } catch (_: Throwable) {
            emptyList()
        }
        if (enabledProviders.isEmpty()) {
            logger.info { "- Authentication by provider: disabled." }
        } else {
            val providerDescriptions = enabledProviders.joinToString(", ") { provider ->
                val type = when (provider.auth) {
                    is com.sympauthy.business.provider.config.ProviderOpenIdConnectConfig -> "OpenID Connect"
                    is com.sympauthy.business.provider.config.ProviderOAuth2Config -> "OAuth2"
                }
                "${provider.name} ($type)"
            }
            logger.info { "- Authentication by provider: $providerDescriptions." }
        }

        val mfaConfig = uncheckedMfaConfig as? EnabledMfaConfig
        val mfaMethods = listOfNotNull("TOTP".takeIf { mfaConfig?.totp == true })
        if (mfaConfig == null || (!mfaConfig.required && mfaMethods.isEmpty())) {
            logger.info { "- MFA disabled." }
        } else {
            val requiredLabel = if (mfaConfig.required) "required" else "optional"
            logger.info { "- MFA enabled ($requiredLabel, ${mfaMethods.joinToString()})." }
        }

        val audiencesCount = try {
            uncheckedAudiencesConfig.orThrow().audiences.size
        } catch (_: Throwable) {
            0
        }
        logger.info { "- ${pluralize(audiencesCount, "audience")}." }

        val clientsCount = try {
            clientManager.listClients().size
        } catch (_: Throwable) {
            0
        }
        logger.info { "- ${pluralize(clientsCount, "client")}." }

        val scopes = try {
            scopeManager.listEnabledScopes()
        } catch (_: Throwable) {
            emptyList()
        }
        val consentableScopesCount = scopes.count { it is com.sympauthy.business.scope.ConsentableUserScope }
        val adminScopesCount =
            scopes.count { it is com.sympauthy.business.scope.GrantableUserScope && it.isAdmin }
        val grantableScopesCount =
            scopes.count { it is com.sympauthy.business.scope.GrantableUserScope && !it.isAdmin }
        val clientScopesCount = scopes.count { it is com.sympauthy.business.scope.ClientScope }
        logger.info {
            "- ${pluralize(scopes.size, "scope")} " +
                    "(${pluralize(consentableScopesCount, "consentable", "consentable")}, " +
                    "${pluralize(grantableScopesCount, "grantable", "grantable")}, " +
                    "${pluralize(adminScopesCount, "admin", "admin")}, " +
                    "${pluralize(clientScopesCount, "client", "client")})."
        }

        val enabledClaims = try {
            claimManager.listEnabledClaims()
        } catch (_: Throwable) {
            emptyList()
        }
        // A claim carrying no kind is a generated one, which Claim.kind is the authority on. Reading the
        // three counts off the same value is what makes them a partition of the total.
        val personalClaimsCount = enabledClaims.count { it.kind == ClaimKind.PERSONAL }
        val applicationClaimsCount = enabledClaims.count { it.kind == ClaimKind.APPLICATION }
        val generatedClaimsCount = enabledClaims.count { it.kind == null }
        logger.info {
            "- ${pluralize(enabledClaims.size, "claim")} " +
                    "(${pluralize(personalClaimsCount, "personal", "personal")}, " +
                    "${pluralize(applicationClaimsCount, "application", "application")}, " +
                    "${pluralize(generatedClaimsCount, "generated", "generated")})."
        }

        val userRulesCount = try {
            scopeGrantingRuleManager.listUserScopeGrantingRules().size
        } catch (_: Throwable) {
            0
        }
        val clientRulesCount = try {
            scopeGrantingRuleManager.listClientScopeGrantingRules().size
        } catch (_: Throwable) {
            0
        }
        val totalRulesCount = userRulesCount + clientRulesCount
        logger.info {
            "- ${pluralize(totalRulesCount, "rule")} " +
                    "(${pluralize(userRulesCount, "user", "user")}, " +
                    "${pluralize(clientRulesCount, "client", "client")})."
        }

        val clientTemplateCount = try {
            clientTemplatesConfig.orNull()?.templates?.size ?: 0
        } catch (_: Throwable) {
            0
        }
        val scopeTemplateCount = try {
            scopeTemplatesConfig.orNull()?.templates?.size ?: 0
        } catch (_: Throwable) {
            0
        }
        val claimTemplateCount = try {
            claimTemplatesConfig.orNull()?.templates?.size ?: 0
        } catch (_: Throwable) {
            0
        }
        val totalTemplateCount = clientTemplateCount + scopeTemplateCount + claimTemplateCount
        logger.info {
            "- ${pluralize(totalTemplateCount, "template")} " +
                    "(${pluralize(clientTemplateCount, "client", "client")}, " +
                    "${pluralize(scopeTemplateCount, "scope", "scope")}, " +
                    "${pluralize(claimTemplateCount, "claim", "claim")})."
        }
    }

    private fun printServingBanner() {
        val urlsConfig = uncheckedUrlsConfig.getOrNull() ?: return
        val entries = mutableListOf<Pair<String, String>>()

        entries.add("OpenAPI documentation" to urlsConfig.getUri(OPENAPI_ENDPOINT).toString())
        entries.add("Swagger UI" to urlsConfig.getUri("$SWAGGER_UI_ENDPOINT/").toString())
        entries.add("Default end-user flow" to urlsConfig.getUri(DEFAULT_WEB_AUTHORIZATION_FLOW_ENDPOINT).toString())

        val enabledAdminConfig = adminConfig as? EnabledAdminConfig
        if (enabledAdminConfig != null && enabledAdminConfig.enabled && enabledAdminConfig.integratedUi) {
            val enabledUrlsConfig = uncheckedUrlsConfig as? EnabledUrlsConfig
            if (enabledUrlsConfig != null) {
                entries.add("Admin UI" to "${enabledUrlsConfig.root}${ADMIN_UI_ENDPOINT}")
            }
        }

        if (entries.isNotEmpty()) {
            logger.info { "SympAuthy v$version is currently serving:" }
            entries.forEach { (label, url) ->
                logger.info { "- $label: $url" }
            }
        }
    }

    @Suppress("MaxLineLength")
    private suspend fun printErrorBanner(configurationErrors: List<Exception>) {
        if (configurationErrors.isEmpty()) {
            logger.info { "No error detected in the configuration." }
        } else {
            logger.error {
                "One or more errors detected in the configuration. This application will NOT OPERATE PROPERLY."
            }
            configurationErrors
                .map { it.getKeyAndLocalizedMessage(messageSource) }
                .forEach { (key, localizedErrorMessage) ->
                    logger.error { "- $key: $localizedErrorMessage" }
                }

            if (!environment.isDefaultActive) {
                logger.info { "The '${DEFAULT_ENVIRONMENT}' environment is not enabled meaning you are missing default configuration of SympAuthy. If it is not intentional, you can enable it by adding '${DEFAULT_ENVIRONMENT}' to micronaut environments. Either by param '--micronaut-environments=${DEFAULT_ENVIRONMENT}' or by environment variable 'MICRONAUT_ENVIRONMENTS=${DEFAULT_ENVIRONMENT}'." }
            }
        }
    }
}
