package com.sympauthy.config.advanced

import com.sympauthy.business.jwt.JwtAlgorithm
import com.sympauthy.config.ConfigParsingContext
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
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.validateIntInRange
import com.sympauthy.config.validatePositiveDuration
import com.sympauthy.platform.configName
import jakarta.inject.Singleton
import java.time.Duration

@Singleton
class AdvancedConfigValidator {

    fun validate(
        ctx: ConfigParsingContext,
        parsed: ParsedAdvancedConfig
    ): EnabledAdvancedConfig? {
        validatePublicKeyAlgorithm(ctx, parsed.publicJwtAlgorithm)
        validateAccessKeyAlgorithm(ctx, parsed.accessJwtAlgorithm)
        validatePrivateKeyAlgorithm(ctx, parsed.privateJwtAlgorithm)
        val hashConfig = validateHashConfig(ctx, HASH_KEY, parsed.hash)
        val invitationConfig = validateInvitationConfig(ctx, parsed.invitation)
        val validationCodeConfig = validateValidationCodeConfig(ctx, parsed.validationCode)
        val paginationConfig = validatePaginationConfig(ctx, parsed.pagination)
        val securityContextConfig = validateSecurityContextConfig(ctx, parsed.securityContext)
        val queueConfig = validateQueueConfig(ctx, parsed.queue)
        val clientEventsTimeout =
            validatePositiveDuration(ctx, "$CLIENT_EVENTS_KEY.timeout", parsed.clientEventsTimeout)
        val circuitBreakers = validateCircuitBreakersConfig(ctx, parsed.circuitBreakers)

        if (ctx.hasErrors) return null
        return EnabledAdvancedConfig(
            keysGenerationStrategy = parsed.keysGenerationStrategy!!,
            publicJwtAlgorithm = parsed.publicJwtAlgorithm!!,
            accessJwtAlgorithm = parsed.accessJwtAlgorithm!!,
            privateJwtAlgorithm = parsed.privateJwtAlgorithm!!,
            hashConfig = hashConfig!!,
            invitationConfig = invitationConfig!!,
            validationCode = validationCodeConfig!!,
            authorizationWebhook = AuthorizationWebhookAdvancedConfig(timeout = parsed.webhookTimeout!!),
            clientEvents = ClientEventsAdvancedConfig(timeout = clientEventsTimeout!!),
            pagination = paginationConfig!!,
            securityContext = securityContextConfig!!,
            queue = queueConfig!!,
            circuitBreakers = circuitBreakers!!
        )
    }

    private fun validateCircuitBreakersConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedCircuitBreakersConfig
    ): CircuitBreakersConfig? {
        val database = validateCircuitBreakerConfig(ctx, parsed.database)
        val providers = validateCircuitBreakerConfig(ctx, parsed.providers)
        val receivers = validateCircuitBreakerConfig(ctx, parsed.receivers)
        if (database == null || providers == null || receivers == null) {
            return null
        }
        return CircuitBreakersConfig(
            database = database,
            providers = providers,
            receivers = receivers
        )
    }

    /**
     * A breaker opening after one failure or more, and staying open for some time.
     */
    private fun validateCircuitBreakerConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedCircuitBreakerConfig
    ): CircuitBreakerConfig? {
        val subCtx = ctx.child()
        if (parsed.failureThreshold != null && parsed.failureThreshold < 1) {
            subCtx.addError(
                configExceptionOf(
                    "${parsed.key}.failure-threshold",
                    "config.advanced.circuit_breakers.invalid_failure_threshold"
                )
            )
        }
        val openDuration = validatePositiveDuration(subCtx, "${parsed.key}.open-duration", parsed.openDuration)
        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.failureThreshold == null || openDuration == null) {
            return null
        }
        return CircuitBreakerConfig(failureThreshold = parsed.failureThreshold, openDuration = openDuration)
    }

    private fun validatePublicKeyAlgorithm(ctx: ConfigParsingContext, algorithm: JwtAlgorithm?) {
        if (algorithm != null && !algorithm.keyAlgorithm.supportsPublicKey) {
            ctx.addError(
                configExceptionOf(
                    "$JWT_KEY.public-alg",
                    "config.advanced.jwt.public_alg.unsupported_public_key",
                    "algorithms" to JwtAlgorithm.entries
                        .filter { it.keyAlgorithm.supportsPublicKey }
                        .joinToString(", ") { it.configName }
                )
            )
        }
    }

    private fun validateAccessKeyAlgorithm(ctx: ConfigParsingContext, algorithm: JwtAlgorithm?) {
        if (algorithm != null && !algorithm.keyAlgorithm.supportsPublicKey) {
            ctx.addError(
                configExceptionOf(
                    "$JWT_KEY.access-alg",
                    "config.advanced.jwt.access_alg.unsupported_public_key",
                    "algorithms" to JwtAlgorithm.entries
                        .filter { it.keyAlgorithm.supportsPublicKey }
                        .joinToString(", ") { it.configName }
                )
            )
        }
    }

    private fun validatePrivateKeyAlgorithm(ctx: ConfigParsingContext, algorithm: JwtAlgorithm?) {
        if (algorithm != null && algorithm.keyAlgorithm.supportsPublicKey) {
            ctx.addError(
                configExceptionOf(
                    "$JWT_KEY.private-alg",
                    "config.advanced.jwt.private_alg.not_symmetric",
                    "algorithms" to JwtAlgorithm.entries
                        .filter { !it.keyAlgorithm.supportsPublicKey }
                        .joinToString(", ") { it.configName }
                )
            )
        }
    }

    private fun validateSecurityContextConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedSecurityContextConfig
    ): SecurityContextConfig? {
        val ip = validateSecurityContextIpConfig(ctx, parsed.ip)
        val geo = validateSecurityContextGeoConfig(ctx, parsed.geo)
        val retention = validateKnownUserRetention(ctx, parsed.knownUserRetention)
        if (ip == null || geo == null || retention == null) {
            return null
        }
        return SecurityContextConfig(ip = ip, geo = geo, knownUserRetention = retention)
    }

    /**
     * How long a place is kept, or null where the deployment wrote none or it is not a lifetime.
     */
    private fun validateKnownUserRetention(ctx: ConfigParsingContext, parsed: Duration?): Duration? {
        return validatePositiveDuration(ctx, "$SECURITY_CONTEXT_KEY.known-user-retention", parsed)
    }

    private fun validateSecurityContextIpConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedSecurityContextIpConfig
    ): SecurityContextIpConfig? {
        val subCtx = ctx.child()
        val headerKey = "$SECURITY_CONTEXT_IP_KEY.header"
        validateHeaderName(subCtx, headerKey, parsed.header)
        if (!subCtx.hasErrors && parsed.header != null && parsed.header in LIST_HEADERS) {
            subCtx.addError(
                configExceptionOf(
                    headerKey,
                    "config.advanced.security_context.client_ip_override_is_a_list",
                    "header" to parsed.header
                )
            )
        }
        ctx.merge(subCtx)
        if (subCtx.hasErrors) {
            return null
        }
        return SecurityContextIpConfig(provider = parsed.provider, header = parsed.header)
    }

    /**
     * The edges named, once each, and every header named for a field spelled as a header name. A
     * qualifier written twice is refused against the index of the repeat rather than folded away.
     */
    private fun validateSecurityContextGeoConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedSecurityContextGeoConfig
    ): SecurityContextGeoConfig? {
        val subCtx = ctx.child()

        val seen = mutableSetOf<String>()
        parsed.providers.forEach { provider ->
            if (!seen.add(provider.implementation.qualifier)) {
                subCtx.addError(
                    configExceptionOf(
                        "$SECURITY_CONTEXT_GEO_KEY.providers[${provider.index}]",
                        "config.advanced.security_context.duplicate_provider",
                        "provider" to provider.implementation.qualifier
                    )
                )
            }
        }

        val headers = parsed.headers
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.country-code", headers.countryCode)
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.region-code", headers.regionCode)
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.region", headers.region)
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.city", headers.city)
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.postal-code", headers.postalCode)
        validateHeaderName(subCtx, "$GEO_HEADERS_KEY.time-zone", headers.timeZone)

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.autoDetect == null) {
            return null
        }
        return SecurityContextGeoConfig(
            autoDetect = parsed.autoDetect,
            providers = parsed.providers.map { it.implementation },
            headers = SecurityContextGeoHeadersConfig(
                countryCode = headers.countryCode,
                regionCode = headers.regionCode,
                region = headers.region,
                city = headers.city,
                postalCode = headers.postalCode,
                timeZone = headers.timeZone
            )
        )
    }

    /**
     * Refuses [name] where it is not a header name any request could carry. RFC 9110 section 5.1
     * calls a field name a token, and [HEADER_NAME] is that set.
     */
    private fun validateHeaderName(ctx: ConfigParsingContext, key: String, name: String?) {
        if (name != null && !HEADER_NAME.matches(name)) {
            ctx.addError(
                configExceptionOf(key, "config.advanced.security_context.invalid_header_name", "header" to name)
            )
        }
    }

    private fun validatePaginationConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedPaginationConfig
    ): PaginationConfig? {
        val subCtx = ctx.child()

        if (parsed.defaultSize != null && parsed.defaultSize <= 0) {
            subCtx.addError(
                configExceptionOf("$PAGINATION_KEY.default-size", "config.advanced.pagination.invalid_default_size")
            )
        }

        if (parsed.maxSize != null && parsed.maxSize <= 0) {
            subCtx.addError(
                configExceptionOf("$PAGINATION_KEY.max-size", "config.advanced.pagination.invalid_max_size")
            )
        }

        if (parsed.defaultSize != null && parsed.maxSize != null &&
            parsed.defaultSize > 0 && parsed.maxSize > 0 && parsed.defaultSize > parsed.maxSize
        ) {
            subCtx.addError(
                configExceptionOf("$PAGINATION_KEY.default-size", "config.advanced.pagination.default_exceeds_max")
            )
        }

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.defaultSize == null || parsed.maxSize == null) {
            return null
        }
        return PaginationConfig(
            defaultSize = parsed.defaultSize,
            maxSize = parsed.maxSize
        )
    }

    /**
     * The queue's timings, each greater than zero, and ordered as the retries need them: a poll no longer than
     * the first retry, which waits for one, and a first retry no longer than the longest.
     */
    private fun validateQueueConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedQueueConfig
    ): QueueConfig? {
        val subCtx = ctx.child()
        val pollInterval = validatePositiveDuration(subCtx, "$QUEUE_KEY.poll-interval", parsed.pollInterval)
        val shutdownGrace = validatePositiveDuration(subCtx, "$QUEUE_KEY.shutdown-grace", parsed.shutdownGrace)
        val firstDelay = validatePositiveDuration(subCtx, "$QUEUE_RETRY_KEY.first-delay", parsed.retryFirstDelay)
        val maxDelay = validatePositiveDuration(subCtx, "$QUEUE_RETRY_KEY.max-delay", parsed.retryMaxDelay)

        if (parsed.batchSize != null && parsed.batchSize <= 0) {
            subCtx.addError(
                configExceptionOf("$QUEUE_KEY.batch-size", "config.advanced.queue.invalid_batch_size")
            )
        }
        if (firstDelay != null && maxDelay != null && firstDelay > maxDelay) {
            subCtx.addError(
                configExceptionOf("$QUEUE_RETRY_KEY.first-delay", "config.advanced.queue.first_delay_exceeds_max")
            )
        }
        if (pollInterval != null && firstDelay != null && pollInterval > firstDelay) {
            subCtx.addError(
                configExceptionOf(
                    "$QUEUE_KEY.poll-interval",
                    "config.advanced.queue.poll_interval_exceeds_first_delay"
                )
            )
        }

        ctx.merge(subCtx)
        if (subCtx.hasErrors || pollInterval == null || parsed.batchSize == null || shutdownGrace == null ||
            firstDelay == null || maxDelay == null
        ) {
            return null
        }
        return QueueConfig(
            pollInterval = pollInterval,
            batchSize = parsed.batchSize,
            shutdownGrace = shutdownGrace,
            retryFirstDelay = firstDelay,
            retryMaxDelay = maxDelay
        )
    }

    private fun validateHashConfig(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        parsed: ParsedHashConfig
    ): HashConfig? {
        val subCtx = ctx.child()

        val costParameter = parsed.costParameter
        if (costParameter != null && (costParameter !in 2..65_535 || !isPowerOf2(costParameter))) {
            subCtx.addError(
                configExceptionOf("$configKeyPrefix.cost-parameter", "config.advanced.hash.invalid_cost_parameter")
            )
        }

        val blockSize = validateIntInRange(
            subCtx,
            "$configKeyPrefix.block-size",
            "config.advanced.hash.invalid_block_size",
            parsed.blockSize,
            1..MAX_HASH_BLOCK_SIZE
        )

        if (blockSize != null) {
            validateIntInRange(
                subCtx,
                "$configKeyPrefix.parallelization-parameter",
                "config.advanced.hash.invalid_parallelization_parameter",
                parsed.parallelizationParameter,
                1..Int.MAX_VALUE / (128 * blockSize * 8)
            )
        }

        if (parsed.saltLength != null &&
            (parsed.saltLength !in Byte.SIZE_BITS..MAX_HASH_SALT_LENGTH || parsed.saltLength % Byte.SIZE_BITS != 0)
        ) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.salt-length",
                    "config.advanced.hash.invalid_salt_length",
                    "min" to Byte.SIZE_BITS,
                    "max" to MAX_HASH_SALT_LENGTH
                )
            )
        }

        validateIntInRange(
            subCtx,
            "$configKeyPrefix.key-length",
            "config.advanced.hash.invalid_key_length",
            parsed.keyLength,
            1..MAX_HASH_KEY_LENGTH
        )

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.costParameter == null || parsed.blockSize == null ||
            parsed.parallelizationParameter == null || parsed.saltLength == null || parsed.keyLength == null
        ) {
            return null
        }
        return HashConfig(
            costParameter = parsed.costParameter,
            blockSize = parsed.blockSize,
            parallelizationParameter = parsed.parallelizationParameter,
            saltLengthInBytes = parsed.saltLength / Byte.SIZE_BITS,
            keyLengthInBytes = parsed.keyLength
        )
    }

    private fun validateInvitationConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedInvitationConfig
    ): InvitationAdvancedConfig? {
        val subCtx = ctx.child()

        validateIntInRange(
            subCtx,
            "$INVITATION_KEY.token-length",
            "config.advanced.invitation.invalid_token_length",
            parsed.tokenLength,
            1..MAX_INVITATION_TOKEN_LENGTH
        )

        validatePositiveDuration(subCtx, "$INVITATION_KEY.default-expiration", parsed.defaultExpiration)
        validatePositiveDuration(subCtx, "$INVITATION_KEY.max-expiration", parsed.maxExpiration)
        if (parsed.defaultExpiration != null && parsed.maxExpiration != null
            && parsed.defaultExpiration > parsed.maxExpiration
        ) {
            subCtx.addError(
                configExceptionOf(
                    "$INVITATION_KEY.default-expiration",
                    "config.advanced.invitation.default_exceeds_max"
                )
            )
        }

        val hashConfig = validateHashConfig(subCtx, INVITATION_HASH_KEY, parsed.hash)

        ctx.merge(subCtx)
        if (subCtx.hasErrors || parsed.tokenLength == null
            || parsed.defaultExpiration == null || parsed.maxExpiration == null
            || hashConfig == null
        ) {
            return null
        }
        return InvitationAdvancedConfig(
            tokenLengthInBytes = parsed.tokenLength,
            defaultExpiration = parsed.defaultExpiration,
            maxExpiration = parsed.maxExpiration,
            hashConfig = hashConfig
        )
    }

    private fun validateValidationCodeConfig(
        ctx: ConfigParsingContext,
        parsed: ParsedValidationCodeConfig
    ): ValidationCodeConfig? {
        validatePositiveDuration(ctx, "$VALIDATION_CODE_KEY.expiration", parsed.expiration)
        validatePositiveDuration(ctx, "$VALIDATION_CODE_KEY.resend-delay", parsed.resendDelay)
        validateIntInRange(
            ctx,
            "$VALIDATION_CODE_KEY.length",
            "config.advanced.validation_code.invalid_length",
            parsed.length,
            1..MAX_VALIDATION_CODE_LENGTH
        )
        if (ctx.hasErrors || parsed.expiration == null || parsed.length == null) {
            return null
        }
        return ValidationCodeConfig(
            expiration = parsed.expiration,
            length = parsed.length,
            resendDelay = parsed.resendDelay
        )
    }

    private fun isPowerOf2(var0: Int): Boolean = (var0 and var0 - 1) == 0

    companion object {
        /**
         * The longest validation code a person can type, digit by digit, from the mail or the text message it is sent
         * in. The length to choose is the one `application-default.yml` ships.
         */
        internal const val MAX_VALIDATION_CODE_LENGTH = 10

        /**
         * The longest invitation token, in bytes, whose link still reaches the authorization endpoint. Its base64url
         * form is about 1,366 characters of the `invitation_token` parameter, which leaves the rest of the 4,096-byte
         * request line the server accepts to the other parameters of the authorization request.
         */
        internal const val MAX_INVITATION_TOKEN_LENGTH = 1024

        /**
         * The largest block size scrypt can hash with. BouncyCastle splits the memory a hash takes into chunks it sizes
         * from the cost parameter and the block size, and with any cost parameter above 2, a block size past this one
         * leaves a chunk too small for the two blocks it writes at a time, so every hash throws.
         */
        internal const val MAX_HASH_BLOCK_SIZE = 512

        /**
         * The longest key, in bytes, scrypt is asked to derive. Far past any length that makes a hash harder to
         * reverse, a longer key only makes every hash slower to compute and every row holding one larger to store.
         */
        internal const val MAX_HASH_KEY_LENGTH = 1024

        /**
         * The longest salt, in bits, generated for a hash. Far past any length that makes a hash harder to reverse, a
         * longer salt only makes every hash slower to compute and every row holding one larger to store.
         */
        internal const val MAX_HASH_SALT_LENGTH = 8192

        /**
         * The shape of an HTTP field name, which RFC 9110 section 5.1 defines as a token.
         */
        private val HEADER_NAME = Regex("[!#\u0024%&'*+\\-.^_`|~0-9A-Za-z]+")

        /**
         * The headers each hop appends to rather than replaces, so their first entry is whatever the caller
         * sent. Read as they stand, they cannot name the client's address.
         */
        private val LIST_HEADERS =
            sortedSetOf(String.CASE_INSENSITIVE_ORDER, "X-Forwarded-For", "Forwarded", "X-Forwarded")
    }
}
