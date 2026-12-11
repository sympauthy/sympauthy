package com.sympauthy.client.openidconnect

import io.micronaut.http.HttpRequest
import io.micronaut.http.MediaType.APPLICATION_JSON
import io.micronaut.http.client.HttpClient
import io.micronaut.http.uri.UriBuilder
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.reactive.awaitFirst
import java.net.URI

@Singleton
class OpenIdConnectDiscoveryClient(
    @Inject private val httpClient: HttpClient
) {

    suspend fun fetchDiscovery(issuerUri: URI): OpenIdConnectDiscoveryResponse {
        val discoveryUri = UriBuilder.of(issuerUri)
            .path(".well-known/openid-configuration")
            .build()
        val httpRequest = HttpRequest.GET<String>(discoveryUri)
            .accept(APPLICATION_JSON)

        return httpClient.retrieve(httpRequest, OpenIdConnectDiscoveryResponse::class.java)
            .awaitFirst()
    }
}
