package com.sympauthy.api.flow

import com.sympauthy.api.InteractiveFlowStepPageUriMapper
import com.sympauthy.api.flow.ProvidersController.Companion.FLOW_PROVIDER_AUTHORIZE_ENDPOINT
import com.sympauthy.api.flow.ProvidersController.Companion.FLOW_PROVIDER_ENDPOINTS
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.provider.EnabledProvider
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getUri
import com.sympauthy.config.urls.orThrow
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class ProviderResourceMapper(
    @Inject private val pageUriMapper: InteractiveFlowStepPageUriMapper,
    @Inject private val uncheckedUrlsConfig: UrlsConfig
) {

    /**
     * Return the [providers] offered to the end-user in [session], each with the URL starting its authorization for
     * that session.
     */
    suspend fun toResources(
        providers: List<EnabledProvider>,
        session: InteractiveFlowSession
    ): List<ProviderResource> {
        val urlsConfig = uncheckedUrlsConfig.orThrow()
        return providers.map { provider ->
            val authorizeUri = urlsConfig.getUri(
                FLOW_PROVIDER_ENDPOINTS + FLOW_PROVIDER_AUTHORIZE_ENDPOINT,
                "providerId" to provider.id
            )
            ProviderResource(
                id = provider.id,
                name = provider.name,
                authorizeUrl = pageUriMapper.appendState(session, authorizeUri).toString()
            )
        }
    }
}
