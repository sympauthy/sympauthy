package com.sympauthy.api.ssf

import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.openid.discovery.PublicKeySetController.Companion.OPENID_JWKS_ENDPOINT
import com.sympauthy.api.ssf.SharedSignalsStreamController.Companion.SSF_STATUS_ENDPOINT
import com.sympauthy.api.ssf.SharedSignalsStreamController.Companion.SSF_STREAM_ENDPOINT
import com.sympauthy.api.ssf.SharedSignalsStreamController.Companion.SSF_VERIFY_ENDPOINT
import com.sympauthy.business.sharedsignals.SharedSignalsStreamManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.config.urls.getUri
import com.sympauthy.config.urls.orThrow
import io.micronaut.http.HttpStatus.NOT_FOUND
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule.IS_ANONYMOUS
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.inject.Inject

/**
 * Serve the discovery document of OpenID Shared Signals Framework 1.0 §7, through which a receiver finds the stream
 * endpoints of its client, while some client of this server has a stream.
 *
 * It is public, as OpenID Connect's is, and answers `404` while no client has a stream: it would publish a
 * transmitter nobody may use, under an issuer the configuration never had to hold to §7.1.
 */
@Secured(IS_ANONYMOUS)
@Controller(SSF_CONFIGURATION_ENDPOINT)
class SharedSignalsConfigurationController(
    @Inject private val streamManager: SharedSignalsStreamManager,
    @Inject private val uncheckedAuthConfig: AuthConfig,
    @Inject private val uncheckedUrlsConfig: UrlsConfig
) {

    @Operation(
        description = "Retrieve the metadata a receiver configures itself from, OpenID Shared Signals Framework " +
            "1.0 §7.1.",
        tags = ["ssf"],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Metadata of this server as a transmitter.",
                useReturnTypeSchema = true
            ),
            ApiResponse(responseCode = "404", description = "- `not_found`: no client of this server has a stream.")
        ]
    )
    @Get
    suspend fun getSharedSignalsConfiguration(): SharedSignalsConfigurationResource {
        if (!streamManager.isTransmitting()) throw httpExceptionOf(NOT_FOUND, "not_found", "description.not_found")
        val urlsConfig = uncheckedUrlsConfig.orThrow()
        return SharedSignalsConfigurationResource(
            specVersion = SPEC_VERSION,
            issuer = uncheckedAuthConfig.orThrow().issuer,
            jwksUri = urlsConfig.getUri(OPENID_JWKS_ENDPOINT).toString(),
            deliveryMethodsSupported = listOf(PUSH_DELIVERY_METHOD),
            configurationEndpoint = urlsConfig.getUri(SSF_STREAM_ENDPOINT).toString(),
            statusEndpoint = urlsConfig.getUri(SSF_STATUS_ENDPOINT).toString(),
            verificationEndpoint = urlsConfig.getUri(SSF_VERIFY_ENDPOINT).toString(),
            defaultSubjects = ALL_SUBJECTS,
            authorizationSchemes = listOf(AuthorizationSchemeResource(specUrn = OAUTH2_SPEC_URN))
        )
    }

    companion object {
        const val SPEC_VERSION = "1_0"
        const val ALL_SUBJECTS = "ALL"

        /**
         * RFC 6749, the scheme a receiver is authorized under at the stream endpoints: a `client_credentials` token.
         */
        const val OAUTH2_SPEC_URN = "urn:ietf:rfc:6749"
    }
}

/**
 * Where the discovery document is served, as §7.2 names it for an issuer with no path.
 */
const val SSF_CONFIGURATION_ENDPOINT = "/.well-known/ssf-configuration"
