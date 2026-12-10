package com.sympauthy.config.advanced

import com.sympauthy.business.jwt.JwtAlgorithm
import com.sympauthy.business.key.CryptoKeysGenerationStrategy
import com.sympauthy.business.securitycontext.edge.GeoProvider
import com.sympauthy.business.securitycontext.edge.IpProvider
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfiguredImplementation
import com.sympauthy.config.PublishedImplementations
import com.sympauthy.config.advanced.AdvancedConfigurationProperties.Companion.ADVANCED_KEY
import com.sympauthy.config.advanced.AuthorizationWebhookConfigurationProperties.Companion.AUTHORIZATION_WEBHOOK_KEY
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.DATABASE_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.PROVIDERS_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.RECEIVERS_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.advanced.ClientEventsConfigurationProperties.Companion.CLIENT_EVENTS_KEY
import com.sympauthy.config.advanced.HashConfigurationProperties.Companion.HASH_KEY
import com.sympauthy.config.advanced.InvitationConfigurationProperties.Companion.INVITATION_KEY
import com.sympauthy.config.advanced.InvitationHashConfigurationProperties.Companion.INVITATION_HASH_KEY
import com.sympauthy.config.advanced.JwtConfigurationProperties.Companion.JWT_KEY
import com.sympauthy.config.advanced.PaginationConfigurationProperties.Companion.PAGINATION_KEY
import com.sympauthy.config.advanced.QueueConfigurationProperties.Companion.QUEUE_KEY
import com.sympauthy.config.advanced.QueueRetryConfigurationProperties.Companion.QUEUE_RETRY_KEY
import com.sympauthy.config.advanced.SecurityContextConfigurationProperties.Companion.SECURITY_CONTEXT_KEY
import com.sympauthy.config.advanced.SecurityContextGeoConfigurationProperties.Companion.SECURITY_CONTEXT_GEO_KEY
import com.sympauthy.config.advanced.SecurityContextGeoHeadersConfigurationProperties.Companion.GEO_HEADERS_KEY
import com.sympauthy.config.advanced.SecurityContextIpConfigurationProperties.Companion.SECURITY_CONTEXT_IP_KEY
import com.sympauthy.config.advanced.ValidationCodeConfigurationProperties.Companion.VALIDATION_CODE_KEY
import jakarta.inject.Singleton
import java.time.Duration

data class ParsedAdvancedConfig(
    val keysGenerationStrategy: ConfiguredImplementation<CryptoKeysGenerationStrategy>?,
    val publicJwtAlgorithm: JwtAlgorithm?,
    val accessJwtAlgorithm: JwtAlgorithm?,
    val privateJwtAlgorithm: JwtAlgorithm?,
    val hash: ParsedHashConfig,
    val invitation: ParsedInvitationConfig,
    val validationCode: ParsedValidationCodeConfig,
    val webhookTimeout: Duration?,
    val clientEventsTimeout: Duration?,
    val pagination: ParsedPaginationConfig,
    val securityContext: ParsedSecurityContextConfig,
    val queue: ParsedQueueConfig,
    val circuitBreakers: ParsedCircuitBreakersConfig
)

data class ParsedCircuitBreakersConfig(
    val database: ParsedCircuitBreakerConfig,
    val providers: ParsedCircuitBreakerConfig,
    val receivers: ParsedCircuitBreakerConfig
)

data class ParsedCircuitBreakerConfig(
    val key: String,
    val failureThreshold: Int?,
    val openDuration: Duration?
)

data class ParsedSecurityContextConfig(
    val ip: ParsedSecurityContextIpConfig,
    val geo: ParsedSecurityContextGeoConfig,
    val knownUserRetention: Duration?
)

data class ParsedSecurityContextIpConfig(
    val provider: ConfiguredImplementation<IpProvider>?,
    val header: String?
)

data class ParsedSecurityContextGeoConfig(
    val autoDetect: Boolean?,
    val providers: List<ParsedGeoProvider>,
    val headers: ParsedSecurityContextGeoHeaders
)

/**
 * An edge a deployment named, and the position it was written at.
 *
 * The position is carried rather than derived because an entry that did not parse is dropped, so
 * what survives is no longer indexed the way the file is — and a refusal naming the wrong line is
 * one an operator corrects in the wrong place.
 */
data class ParsedGeoProvider(
    val index: Int,
    val implementation: ConfiguredImplementation<GeoProvider>
)

data class ParsedSecurityContextGeoHeaders(
    val countryCode: String?,
    val regionCode: String?,
    val region: String?,
    val city: String?,
    val postalCode: String?,
    val timeZone: String?
)

data class ParsedInvitationConfig(
    val tokenLength: Int?,
    val defaultExpiration: Duration?,
    val maxExpiration: Duration?,
    val hash: ParsedHashConfig
)

data class ParsedHashConfig(
    val costParameter: Int?,
    val blockSize: Int?,
    val parallelizationParameter: Int?,
    val saltLength: Int?,
    val keyLength: Int?
)

data class ParsedPaginationConfig(
    val defaultSize: Int?,
    val maxSize: Int?
)

data class ParsedQueueConfig(
    val pollInterval: Duration?,
    val batchSize: Int?,
    val shutdownGrace: Duration?,
    val retryFirstDelay: Duration?,
    val retryMaxDelay: Duration?
)

data class ParsedValidationCodeConfig(
    val expiration: Duration?,
    val length: Int?,
    val resendDelay: Duration?
)

@Singleton
class AdvancedConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        properties: AdvancedConfigurationProperties,
        keysGenerationStrategies: PublishedImplementations<CryptoKeysGenerationStrategy>,
        jwtProperties: JwtConfigurationProperties,
        hashProperties: HashConfigurationProperties,
        invitationProperties: InvitationConfigurationProperties,
        invitationHashProperties: InvitationHashConfigurationProperties,
        validationCodeProperties: ValidationCodeConfigurationProperties,
        authorizationWebhookProperties: AuthorizationWebhookConfigurationProperties,
        clientEventsProperties: ClientEventsConfigurationProperties,
        paginationProperties: PaginationConfigurationProperties,
        securityContextProperties: SecurityContextConfigurationProperties,
        ipProperties: SecurityContextIpConfigurationProperties,
        geoProperties: SecurityContextGeoConfigurationProperties,
        geoHeadersProperties: SecurityContextGeoHeadersConfigurationProperties,
        ipProviders: PublishedImplementations<IpProvider>,
        geoProviders: PublishedImplementations<GeoProvider>,
        queueProperties: QueueConfigurationProperties,
        queueRetryProperties: QueueRetryConfigurationProperties,
        databaseCircuitBreakerProperties: DatabaseCircuitBreakerConfigurationProperties,
        providersCircuitBreakerProperties: ProvidersCircuitBreakerConfigurationProperties,
        receiversCircuitBreakerProperties: ReceiversCircuitBreakerConfigurationProperties
    ): ParsedAdvancedConfig {
        val keysGenerationStrategy = ctx.parse {
            parser.getImplementationOrThrow(
                properties, "$ADVANCED_KEY.keys-generation-strategy", keysGenerationStrategies,
                AdvancedConfigurationProperties::keysGenerationStrategy
            )
        }

        val publicJwtAlgorithm = ctx.parse {
            parser.getEnumOrThrow<JwtConfigurationProperties, JwtAlgorithm>(
                jwtProperties, "$JWT_KEY.public-alg",
                JwtConfigurationProperties::publicAlg
            )
        }

        val accessJwtAlgorithm = ctx.parse {
            parser.getEnumOrThrow<JwtConfigurationProperties, JwtAlgorithm>(
                jwtProperties, "$JWT_KEY.access-alg",
                JwtConfigurationProperties::accessAlg
            )
        }

        val privateJwtAlgorithm = ctx.parse {
            parser.getEnumOrThrow<JwtConfigurationProperties, JwtAlgorithm>(
                jwtProperties, "$JWT_KEY.private-alg",
                JwtConfigurationProperties::privateAlg
            )
        }

        val hash = parseHashConfig(ctx, HASH_KEY, hashProperties)
        val invitation = parseInvitationConfig(ctx, invitationProperties, invitationHashProperties)
        val validationCode = parseValidationCodeConfig(ctx, validationCodeProperties)

        val webhookTimeout = ctx.parse {
            parser.getDurationOrThrow(
                authorizationWebhookProperties, "$AUTHORIZATION_WEBHOOK_KEY.timeout",
                AuthorizationWebhookConfigurationProperties::timeout
            )
        }

        val clientEventsTimeout = ctx.parse {
            parser.getDurationOrThrow(
                clientEventsProperties, "$CLIENT_EVENTS_KEY.timeout",
                ClientEventsConfigurationProperties::timeout
            )
        }

        val pagination = parsePaginationConfig(ctx, paginationProperties)
        val securityContext = ParsedSecurityContextConfig(
            ip = parseSecurityContextIpConfig(ctx, ipProperties, ipProviders),
            geo = parseSecurityContextGeoConfig(ctx, geoProperties, geoHeadersProperties, geoProviders),
            knownUserRetention = ctx.parse {
                parser.getDurationOrThrow(
                    securityContextProperties, "$SECURITY_CONTEXT_KEY.known-user-retention",
                    SecurityContextConfigurationProperties::knownUserRetention
                )
            }
        )

        return ParsedAdvancedConfig(
            keysGenerationStrategy = keysGenerationStrategy,
            publicJwtAlgorithm = publicJwtAlgorithm,
            accessJwtAlgorithm = accessJwtAlgorithm,
            privateJwtAlgorithm = privateJwtAlgorithm,
            hash = hash,
            invitation = invitation,
            validationCode = validationCode,
            webhookTimeout = webhookTimeout,
            clientEventsTimeout = clientEventsTimeout,
            pagination = pagination,
            securityContext = securityContext,
            queue = parseQueueConfig(ctx, queueProperties, queueRetryProperties),
            circuitBreakers = ParsedCircuitBreakersConfig(
                database = parseCircuitBreakerConfig(
                    ctx, DATABASE_CIRCUIT_BREAKER_KEY, databaseCircuitBreakerProperties
                ),
                providers = parseCircuitBreakerConfig(
                    ctx, PROVIDERS_CIRCUIT_BREAKER_KEY, providersCircuitBreakerProperties
                ),
                receivers = parseCircuitBreakerConfig(
                    ctx, RECEIVERS_CIRCUIT_BREAKER_KEY, receiversCircuitBreakerProperties
                )
            )
        )
    }

    private fun parseCircuitBreakerConfig(
        ctx: ConfigParsingContext,
        key: String,
        properties: CircuitBreakerConfigurationProperties
    ): ParsedCircuitBreakerConfig {
        val subCtx = ctx.child()
        val failureThreshold = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$key.failure-threshold",
                CircuitBreakerConfigurationProperties::failureThreshold
            )
        }
        val openDuration = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$key.open-duration",
                CircuitBreakerConfigurationProperties::openDuration
            )
        }
        ctx.merge(subCtx)
        return ParsedCircuitBreakerConfig(
            key = key,
            failureThreshold = failureThreshold,
            openDuration = openDuration
        )
    }

    private fun parseQueueConfig(
        ctx: ConfigParsingContext,
        properties: QueueConfigurationProperties,
        retryProperties: QueueRetryConfigurationProperties
    ): ParsedQueueConfig {
        val subCtx = ctx.child()
        val pollInterval = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$QUEUE_KEY.poll-interval",
                QueueConfigurationProperties::pollInterval
            )
        }
        val batchSize = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$QUEUE_KEY.batch-size",
                QueueConfigurationProperties::batchSize
            )
        }
        val shutdownGrace = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$QUEUE_KEY.shutdown-grace",
                QueueConfigurationProperties::shutdownGrace
            )
        }
        val retryFirstDelay = subCtx.parse {
            parser.getDurationOrThrow(
                retryProperties, "$QUEUE_RETRY_KEY.first-delay",
                QueueRetryConfigurationProperties::firstDelay
            )
        }
        val retryMaxDelay = subCtx.parse {
            parser.getDurationOrThrow(
                retryProperties, "$QUEUE_RETRY_KEY.max-delay",
                QueueRetryConfigurationProperties::maxDelay
            )
        }
        ctx.merge(subCtx)
        return ParsedQueueConfig(
            pollInterval = pollInterval,
            batchSize = batchSize,
            shutdownGrace = shutdownGrace,
            retryFirstDelay = retryFirstDelay,
            retryMaxDelay = retryMaxDelay
        )
    }

    /**
     * The one proxy a deployment named as nearest, and the header it named instead.
     */
    private fun parseSecurityContextIpConfig(
        ctx: ConfigParsingContext,
        properties: SecurityContextIpConfigurationProperties,
        ipProviders: PublishedImplementations<IpProvider>
    ): ParsedSecurityContextIpConfig {
        val provider = ctx.parse {
            parser.getImplementation(
                properties, "$SECURITY_CONTEXT_IP_KEY.provider", ipProviders,
                SecurityContextIpConfigurationProperties::provider
            )
        }
        val header = ctx.parse {
            parser.getString(
                properties, "$SECURITY_CONTEXT_IP_KEY.header",
                SecurityContextIpConfigurationProperties::header
            )
        }
        return ParsedSecurityContextIpConfig(provider = provider, header = header)
    }

    /**
     * The edges a deployment named for a location, in the order it wrote them, each refused against
     * the index it was written at.
     */
    private fun parseSecurityContextGeoConfig(
        ctx: ConfigParsingContext,
        properties: SecurityContextGeoConfigurationProperties,
        headersProperties: SecurityContextGeoHeadersConfigurationProperties,
        geoProviders: PublishedImplementations<GeoProvider>
    ): ParsedSecurityContextGeoConfig {
        val autoDetect = ctx.parse {
            parser.getBooleanOrThrow(
                properties, "$SECURITY_CONTEXT_GEO_KEY.auto-detect",
                SecurityContextGeoConfigurationProperties::autoDetect
            )
        }
        val providers = properties.providers
            ?.mapIndexedNotNull { index, value ->
                val key = "$SECURITY_CONTEXT_GEO_KEY.providers[$index]"
                ctx.parse { parser.getImplementationOrThrow(properties, key, geoProviders) { value } }
                    ?.let { ParsedGeoProvider(index, it) }
            }
            ?: emptyList()
        return ParsedSecurityContextGeoConfig(
            autoDetect = autoDetect,
            providers = providers,
            headers = parseSecurityContextGeoHeaders(ctx, headersProperties)
        )
    }

    private fun parseSecurityContextGeoHeaders(
        ctx: ConfigParsingContext,
        properties: SecurityContextGeoHeadersConfigurationProperties
    ): ParsedSecurityContextGeoHeaders {
        fun header(key: String, value: (SecurityContextGeoHeadersConfigurationProperties) -> String?) = ctx.parse {
            parser.getString(properties, "$GEO_HEADERS_KEY.$key", value)
        }
        return ParsedSecurityContextGeoHeaders(
            countryCode = header("country-code", SecurityContextGeoHeadersConfigurationProperties::countryCode),
            regionCode = header("region-code", SecurityContextGeoHeadersConfigurationProperties::regionCode),
            region = header("region", SecurityContextGeoHeadersConfigurationProperties::region),
            city = header("city", SecurityContextGeoHeadersConfigurationProperties::city),
            postalCode = header("postal-code", SecurityContextGeoHeadersConfigurationProperties::postalCode),
            timeZone = header("time-zone", SecurityContextGeoHeadersConfigurationProperties::timeZone)
        )
    }

    private fun parsePaginationConfig(
        ctx: ConfigParsingContext,
        properties: PaginationConfigurationProperties
    ): ParsedPaginationConfig {
        val subCtx = ctx.child()
        val defaultSize = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$PAGINATION_KEY.default-size",
                PaginationConfigurationProperties::defaultSize
            )
        }
        val maxSize = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$PAGINATION_KEY.max-size",
                PaginationConfigurationProperties::maxSize
            )
        }
        ctx.merge(subCtx)
        return ParsedPaginationConfig(
            defaultSize = defaultSize,
            maxSize = maxSize
        )
    }

    private fun parseHashConfig(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        properties: HashConfigurationProperties
    ): ParsedHashConfig {
        return parseHashConfigFrom(
            ctx, configKeyPrefix, properties,
            HashConfigurationProperties::costParameter,
            HashConfigurationProperties::blockSize,
            HashConfigurationProperties::parallelizationParameter,
            HashConfigurationProperties::saltLength,
            HashConfigurationProperties::keyLength
        )
    }

    private fun parseInvitationHashConfig(
        ctx: ConfigParsingContext,
        properties: InvitationHashConfigurationProperties
    ): ParsedHashConfig {
        return parseHashConfigFrom(
            ctx, INVITATION_HASH_KEY, properties,
            InvitationHashConfigurationProperties::costParameter,
            InvitationHashConfigurationProperties::blockSize,
            InvitationHashConfigurationProperties::parallelizationParameter,
            InvitationHashConfigurationProperties::saltLength,
            InvitationHashConfigurationProperties::keyLength
        )
    }

    private fun <C : Any> parseHashConfigFrom(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        properties: C,
        costParameterAccessor: (C) -> String?,
        blockSizeAccessor: (C) -> String?,
        parallelizationParameterAccessor: (C) -> String?,
        saltLengthAccessor: (C) -> String?,
        keyLengthAccessor: (C) -> String?
    ): ParsedHashConfig {
        val subCtx = ctx.child()
        val costParameter = subCtx.parse {
            parser.getIntOrThrow(properties, "$configKeyPrefix.cost-parameter", costParameterAccessor)
        }
        val blockSize = subCtx.parse {
            parser.getIntOrThrow(properties, "$configKeyPrefix.block-size", blockSizeAccessor)
        }
        val parallelizationParameter = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$configKeyPrefix.parallelization-parameter", parallelizationParameterAccessor
            )
        }
        val saltLength = subCtx.parse {
            parser.getIntOrThrow(properties, "$configKeyPrefix.salt-length", saltLengthAccessor)
        }
        val keyLength = subCtx.parse {
            parser.getIntOrThrow(properties, "$configKeyPrefix.key-length", keyLengthAccessor)
        }
        ctx.merge(subCtx)
        return ParsedHashConfig(
            costParameter = costParameter,
            blockSize = blockSize,
            parallelizationParameter = parallelizationParameter,
            saltLength = saltLength,
            keyLength = keyLength
        )
    }

    private fun parseInvitationConfig(
        ctx: ConfigParsingContext,
        properties: InvitationConfigurationProperties,
        hashProperties: InvitationHashConfigurationProperties
    ): ParsedInvitationConfig {
        val subCtx = ctx.child()
        val tokenLength = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$INVITATION_KEY.token-length",
                InvitationConfigurationProperties::tokenLength
            )
        }
        val defaultExpiration = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$INVITATION_KEY.default-expiration",
                InvitationConfigurationProperties::defaultExpiration
            )
        }
        val maxExpiration = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$INVITATION_KEY.max-expiration",
                InvitationConfigurationProperties::maxExpiration
            )
        }
        val hash = parseInvitationHashConfig(subCtx, hashProperties)
        ctx.merge(subCtx)
        return ParsedInvitationConfig(
            tokenLength = tokenLength,
            defaultExpiration = defaultExpiration,
            maxExpiration = maxExpiration,
            hash = hash
        )
    }

    private fun parseValidationCodeConfig(
        ctx: ConfigParsingContext,
        properties: ValidationCodeConfigurationProperties
    ): ParsedValidationCodeConfig {
        val subCtx = ctx.child()
        val expiration = subCtx.parse {
            parser.getDurationOrThrow(
                properties, "$VALIDATION_CODE_KEY.expiration",
                ValidationCodeConfigurationProperties::expiration
            )
        }
        val length = subCtx.parse {
            parser.getIntOrThrow(
                properties, "$VALIDATION_CODE_KEY.length",
                ValidationCodeConfigurationProperties::length
            )
        }
        val resendDelay = subCtx.parse {
            parser.getDuration(
                properties, "$VALIDATION_CODE_KEY.resend-delay",
                ValidationCodeConfigurationProperties::resendDelay
            )
        }
        ctx.merge(subCtx)
        return ParsedValidationCodeConfig(
            expiration = expiration,
            length = length,
            resendDelay = resendDelay
        )
    }
}
