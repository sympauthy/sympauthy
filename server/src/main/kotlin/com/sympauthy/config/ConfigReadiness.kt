package com.sympauthy.config

import com.sympauthy.config.actas.ActAsRulesConfig
import com.sympauthy.config.admin.AdminConfig
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.audience.AudiencesConfig
import com.sympauthy.config.audit.AuditConfig
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.claim.ClaimTemplatesConfig
import com.sympauthy.config.claim.ClaimsConfig
import com.sympauthy.config.client.ClientTemplatesConfig
import com.sympauthy.config.client.ClientsConfig
import com.sympauthy.config.cors.CorsConfig
import com.sympauthy.config.features.FeaturesConfig
import com.sympauthy.config.flow.AuthorizationFlowsConfig
import com.sympauthy.config.invitation.BootstrapInvitationsConfig
import com.sympauthy.config.mfa.MfaConfig
import com.sympauthy.config.provider.ProvidersConfig
import com.sympauthy.config.receiver.ReceiversConfig
import com.sympauthy.config.scope.ScopeGrantingRulesConfig
import com.sympauthy.config.scope.ScopeTemplatesConfig
import com.sympauthy.config.scope.ScopesConfig
import com.sympauthy.config.ssl.SslConfig
import com.sympauthy.config.ui.UIConfig
import com.sympauthy.config.urls.UrlsConfig
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

/**
 * The configuration answering, across every domain it is split into, whether it is usable.
 *
 * This is a departure from the artifacts a configuration domain is otherwise written as: everything
 * else here is per-domain, and this holds every domain's model at once. It has to, because an
 * operator is owed one verdict on the file they wrote rather than one per section of it, and no
 * single domain can give that.
 *
 * Every configuration bean therefore belongs in this constructor. One left out is a section whose
 * errors never reach readiness, which looks from the outside exactly like a section with no errors.
 */
@Singleton
class ConfigReadiness(
    @Inject private val unboundConfigurationKeys: UnboundConfigurationKeys,
    @Inject private val actAsRulesConfig: Flow<ActAsRulesConfig>,
    @Inject private val adminConfig: AdminConfig,
    @Inject private val advancedConfig: AdvancedConfig,
    @Inject private val audiencesConfig: AudiencesConfig,
    @Inject private val auditConfig: AuditConfig,
    @Inject private val authConfig: AuthConfig,
    @Inject private val authorizationFlowsConfig: AuthorizationFlowsConfig,
    @Inject private val claimTemplatesConfig: ClaimTemplatesConfig,
    @Inject private val claimsConfig: ClaimsConfig,
    @Inject private val clientTemplatesConfig: Flow<ClientTemplatesConfig>,
    @Inject private val clientsConfig: Flow<ClientsConfig>,
    @Inject private val corsConfig: CorsConfig,
    @Inject private val featuresConfig: FeaturesConfig,
    @Inject private val mfaConfig: MfaConfig,
    @Inject private val rulesConfig: Flow<ScopeGrantingRulesConfig>,
    @Inject private val scopeTemplatesConfig: ScopeTemplatesConfig,
    @Inject private val scopesConfig: ScopesConfig,
    @Inject private val sslConfig: SslConfig,
    @Inject private val uiConfig: UIConfig,
    @Inject private val urlsConfig: UrlsConfig,
    @Inject private val providersConfig: ProvidersConfig,
    @Inject private val receiversConfig: ReceiversConfig,
    @Inject private val bootstrapInvitationsConfig: BootstrapInvitationsConfig
) {
    /**
     * List of synchronous configuration objects.
     */
    private val configs = listOf(
        adminConfig,
        advancedConfig,
        audiencesConfig,
        auditConfig,
        authConfig,
        authorizationFlowsConfig,
        bootstrapInvitationsConfig,
        claimTemplatesConfig,
        claimsConfig,
        corsConfig,
        featuresConfig,
        mfaConfig,
        scopeTemplatesConfig,
        scopesConfig,
        sslConfig,
        uiConfig,
        urlsConfig,
        providersConfig,
        receiversConfig
    )

    /**
     * List of asynchronous configuration objects.
     */
    private val flowConfigs = listOf(
        actAsRulesConfig,
        clientTemplatesConfig,
        clientsConfig,
        rulesConfig
    )

    /**
     * Retrieves all configuration errors from the configurations.
     *
     * The keys that bind to nothing come first: a key no domain reads is reported by none of them, and
     * a file naming one is usually a file where the value below it is missing everywhere else too.
     */
    suspend fun getConfigurationErrors(): List<Exception> {
        val asyncConfigs = flowConfigs.mapNotNull {
            try {
                it.firstOrNull()
            } catch (_: Throwable) {
                null
            }
        }
        return unboundConfigurationKeys.configurationErrors +
            (asyncConfigs + configs).flatMap { it.configurationErrors ?: emptyList() }
    }
}
