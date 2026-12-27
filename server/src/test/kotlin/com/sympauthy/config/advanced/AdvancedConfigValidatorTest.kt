package com.sympauthy.config.advanced

import com.sympauthy.business.jwt.JwtAlgorithm
import com.sympauthy.business.key.CryptoKeysGenerationStrategy
import com.sympauthy.business.securitycontext.edge.GeoProvider
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfiguredImplementation
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.DATABASE_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.PROVIDERS_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.advanced.CircuitBreakerConfigurationProperties.Companion.RECEIVERS_CIRCUIT_BREAKER_KEY
import com.sympauthy.config.exception.configExceptionOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

class AdvancedConfigValidatorTest {

    private val validator = AdvancedConfigValidator()

    @Test
    fun `validate - Return no configuration when a pagination bound did not parse`() {
        val ctx = ConfigParsingContext()
        ctx.addError(configExceptionOf("advanced.pagination.max-size", "config.missing"))

        val config = validator.validate(ctx, parsedConfig(ParsedPaginationConfig(20, null)))

        assertNull(config)
    }

    @Test
    fun `validate - Keep the configured pagination bounds`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ParsedPaginationConfig(50, 500)))

        assertNotNull(config)
        assertEquals(50, config!!.pagination.defaultSize)
        assertEquals(500, config.pagination.maxSize)
    }

    @Test
    fun `validate - Reject a default page size below one`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ParsedPaginationConfig(0, 100)))

        assertNull(config)
        assertEquals(
            listOf("config.advanced.pagination.invalid_default_size"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Reject a maximum page size below one`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ParsedPaginationConfig(20, 0)))

        assertNull(config)
        assertEquals(
            listOf("config.advanced.pagination.invalid_max_size"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Reject a default page size above the maximum`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ParsedPaginationConfig(200, 100)))

        assertNull(config)
        assertEquals(
            listOf("config.advanced.pagination.default_exceeds_max"),
            ctx.errors.map { it.messageId }
        )
    }

    @Test
    fun `validate - Reject a geo provider listed twice`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(geoProviders = listOf("cloudflare", "gcp", "cloudflare")))

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.security-context.geo.providers[2]" to
                    "config.advanced.security_context.duplicate_provider"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
        assertEquals(mapOf("provider" to "cloudflare"), ctx.errors.single().values)
    }

    /**
     * The list reaching the validator holds only what parsed, so an entry the parser dropped leaves
     * a gap. The duplicate is reported against the position in the file rather than the position in
     * what is left of it, which is the line the operator has to edit.
     */
    @Test
    fun `validate - Report a duplicate against the position it was written at`() {
        val ctx = ConfigParsingContext()
        val parsed = parsedConfig(geoProvidersAt = listOf(1 to "cloudflare", 2 to "cloudflare"))

        assertNull(validator.validate(ctx, parsed))
        assertEquals(
            listOf(
                "advanced.security-context.geo.providers[2]" to
                    "config.advanced.security_context.duplicate_provider"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Keep the geo providers in the order they were written`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(geoProviders = listOf("gcp", "cloudflare")))

        assertNotNull(config)
        assertEquals(listOf("gcp", "cloudflare"), config!!.securityContext.geo.providers.map { it.qualifier })
    }

    @Test
    fun `validate - Name no proxy and no header where the deployment configured nothing`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig())

        assertNotNull(config)
        assertNull(config!!.securityContext.ip.provider)
        assertEquals(emptyList<String>(), config.securityContext.geo.providers.map { it.qualifier })
        assertEquals(false, config.securityContext.geo.autoDetect)
    }

    @Test
    fun `validate - Reject a header named for the address that no request could carry`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ipHeader = "X Forwarded For"))

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.security-context.ip.header" to
                    "config.advanced.security_context.invalid_header_name"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
        assertEquals(mapOf("header" to "X Forwarded For"), ctx.errors.single().values)
    }

    @ParameterizedTest
    @ValueSource(strings = ["X-Forwarded-For", "x-forwarded-for", "Forwarded", "X-Forwarded"])
    fun `validate - Reject a header named for the address that carries a list the caller starts`(header: String) {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ipHeader = header))

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.security-context.ip.header" to
                    "config.advanced.security_context.client_ip_override_is_a_list"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
        assertEquals(mapOf("header" to header), ctx.errors.single().values)
    }

    @Test
    fun `validate - Keep a single-value header named for the address`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ipHeader = "X-Real-IP"))

        assertNotNull(config)
        assertEquals("X-Real-IP", config!!.securityContext.ip.header)
    }

    @Test
    fun `validate - Reject a header named for a location field that no request could carry`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(cityHeader = "X-Real-IP:"))

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.security-context.geo.headers.city" to
                    "config.advanced.security_context.invalid_header_name"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Keep a header spelled the way a header name is spelled`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(ipHeader = "X-My-Proxy-Ip"))

        assertNotNull(config)
        assertEquals("X-My-Proxy-Ip", config!!.securityContext.ip.header)
    }

    @Test
    fun `validate - Keep the retention the deployment wrote`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(knownUserRetention = Duration.ofDays(30)))

        assertNotNull(config)
        assertEquals(Duration.ofDays(30), config!!.securityContext.knownUserRetention)
    }

    /** A retention of nothing would have the sweep delete rows as fast as the flows writing them commit. */
    @Test
    fun `validate - Reject a retention of zero`() {
        val ctx = ConfigParsingContext()

        assertNull(validator.validate(ctx, parsedConfig(knownUserRetention = Duration.ZERO)))

        assertEquals(
            listOf(
                "advanced.security-context.known-user-retention" to "config.duration.not_positive"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Reject a client events timeout of zero`() {
        val ctx = ConfigParsingContext()

        assertNull(validator.validate(ctx, parsedConfig(clientEventsTimeout = Duration.ZERO)))

        assertEquals(
            listOf("advanced.client-events.timeout" to "config.duration.not_positive"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Reject a negative retention`() {
        val ctx = ConfigParsingContext()

        assertNull(validator.validate(ctx, parsedConfig(knownUserRetention = Duration.ofDays(-1))))

        assertEquals(
            listOf(
                "advanced.security-context.known-user-retention" to "config.duration.not_positive"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse every lifetime of zero, under the key it was written at`() {
        val ctx = ConfigParsingContext()

        val validated = validator.validate(
            ctx,
            parsedConfig(
                invitationDefaultExpiration = Duration.ZERO,
                invitationMaxExpiration = Duration.ZERO,
                validationCodeExpiration = Duration.ZERO,
                validationCodeResendDelay = Duration.ZERO
            )
        )

        assertNull(validated)
        assertEquals(
            listOf(
                "advanced.invitation.default-expiration",
                "advanced.invitation.max-expiration",
                "advanced.validation-code.expiration",
                "advanced.validation-code.resend-delay"
            ),
            ctx.errors.filter { it.messageId == "config.duration.not_positive" }.map { it.key }
        )
    }

    @Test
    fun `validate - Keep the queue's timings`() {
        val ctx = ConfigParsingContext()

        val queue = validator.validate(ctx, parsedConfig())?.queue

        assertNotNull(queue)
        assertEquals(Duration.ofSeconds(5), queue!!.pollInterval)
        assertEquals(50, queue.batchSize)
        assertEquals(Duration.ofSeconds(5), queue.shutdownGrace)
        assertEquals(Duration.ofSeconds(10), queue.retryFirstDelay)
        assertEquals(Duration.ofMinutes(2), queue.retryMaxDelay)
    }

    @Test
    fun `validate - Refuse a queue timing that is not greater than zero`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(queue = shippedQueue.copy(pollInterval = Duration.ZERO, shutdownGrace = Duration.ZERO))
        )

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.queue.poll-interval" to "config.duration.not_positive",
                "advanced.queue.shutdown-grace" to "config.duration.not_positive"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a queue batch size below one`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(queue = shippedQueue.copy(batchSize = 0)))

        assertNull(config)
        assertEquals(
            listOf("advanced.queue.batch-size" to "config.advanced.queue.invalid_batch_size"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a first retry delay longer than the maximum`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(queue = shippedQueue.copy(retryFirstDelay = Duration.ofMinutes(3)))
        )

        assertNull(config)
        assertEquals(
            listOf("advanced.queue.retry.first-delay" to "config.advanced.queue.first_delay_exceeds_max"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Refuse a poll interval longer than the first retry delay`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(queue = shippedQueue.copy(pollInterval = Duration.ofSeconds(20)))
        )

        assertNull(config)
        assertEquals(
            listOf("advanced.queue.poll-interval" to "config.advanced.queue.poll_interval_exceeds_first_delay"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Keep each circuit breaker's threshold and open duration`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(
                databaseCircuitBreaker = ParsedCircuitBreakerConfig(
                    DATABASE_CIRCUIT_BREAKER_KEY, 2, Duration.ofSeconds(10)
                )
            )
        )

        assertEquals(CircuitBreakerConfig(2, Duration.ofSeconds(10)), config?.circuitBreakers?.database)
        assertEquals(CircuitBreakersConfig.SHIPPED.providers, config?.circuitBreakers?.providers)
    }

    @Test
    fun `validate - Refuse a circuit breaker opening on no failure, or open for no time`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(
                databaseCircuitBreaker = ParsedCircuitBreakerConfig(DATABASE_CIRCUIT_BREAKER_KEY, 0, Duration.ZERO)
            )
        )

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.circuit-breakers.database.failure-threshold" to
                    "config.advanced.circuit_breakers.invalid_failure_threshold",
                "advanced.circuit-breakers.database.open-duration" to "config.duration.not_positive"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Keep hs256 as the private algorithm`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(privateJwtAlgorithm = JwtAlgorithm.HS256))

        assertNotNull(config)
        assertEquals(JwtAlgorithm.HS256, config!!.privateJwtAlgorithm)
    }

    @Test
    fun `validate - Refuse a private algorithm with a public key`() {
        (JwtAlgorithm.entries - JwtAlgorithm.HS256).forEach { algorithm ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(privateJwtAlgorithm = algorithm))

            assertNull(config, "$algorithm")
            assertEquals(
                listOf("advanced.jwt.private-alg" to "config.advanced.jwt.private_alg.not_symmetric"),
                ctx.errors.map { it.key to it.messageId },
                "$algorithm"
            )
            assertEquals("hs256", ctx.errors.single().values["algorithms"], "$algorithm")
        }
    }

    @Test
    fun `validate - Refuse a public or access algorithm with no public key, listing the ones a file may write`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(publicJwtAlgorithm = JwtAlgorithm.HS256, accessJwtAlgorithm = JwtAlgorithm.HS256)
        )

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.jwt.public-alg" to "config.advanced.jwt.public_alg.unsupported_public_key",
                "advanced.jwt.access-alg" to "config.advanced.jwt.access_alg.unsupported_public_key"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
        ctx.errors.forEach { assertEquals("rs256, ps256, es256", it.values["algorithms"], it.key) }
    }

    @Test
    fun `validate - Keep the salt length in bytes`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(saltLength = 128, invitationSaltLength = 64))

        assertNotNull(config)
        assertEquals(16, config!!.hashConfig.saltLengthInBytes)
        assertEquals(8, config.invitationConfig.hashConfig.saltLengthInBytes)
    }

    @Test
    fun `validate - Keep a salt length from 8 bits to the maximum`() {
        listOf(8, AdvancedConfigValidator.MAX_HASH_SALT_LENGTH).forEach { saltLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(saltLength = saltLength))

            assertNotNull(config, "salt length $saltLength")
            assertEquals(saltLength / 8, config!!.hashConfig.saltLengthInBytes, "salt length $saltLength")
        }
    }

    @Test
    fun `validate - Refuse a salt length below 8 bits or above the maximum`() {
        listOf(0, -8, AdvancedConfigValidator.MAX_HASH_SALT_LENGTH + 8, 6_000_000).forEach { saltLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(saltLength = saltLength))

            assertNull(config, "salt length $saltLength")
            assertEquals(
                listOf("advanced.hash.salt-length" to "config.advanced.hash.invalid_salt_length"),
                ctx.errors.map { it.key to it.messageId },
                "salt length $saltLength"
            )
            assertEquals(
                mapOf("min" to 8, "max" to AdvancedConfigValidator.MAX_HASH_SALT_LENGTH),
                ctx.errors.single().values,
                "salt length $saltLength"
            )
        }
    }

    @Test
    fun `validate - Refuse a salt length that is not a whole number of bytes`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(ctx, parsedConfig(invitationSaltLength = 12))

        assertNull(config)
        assertEquals(
            listOf("advanced.invitation.hash.salt-length" to "config.advanced.hash.invalid_salt_length"),
            ctx.errors.map { it.key to it.messageId }
        )
    }

    @Test
    fun `validate - Keep a key length from one byte to the maximum`() {
        listOf(1, AdvancedConfigValidator.MAX_HASH_KEY_LENGTH).forEach { keyLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(keyLength = keyLength, invitationKeyLength = keyLength))

            assertNotNull(config, "key length $keyLength")
            assertEquals(keyLength, config!!.hashConfig.keyLengthInBytes, "key length $keyLength")
            assertEquals(keyLength, config.invitationConfig.hashConfig.keyLengthInBytes, "key length $keyLength")
        }
    }

    @Test
    fun `validate - Refuse a key length below one byte or above the maximum`() {
        listOf(0, -1, AdvancedConfigValidator.MAX_HASH_KEY_LENGTH + 1, 6_000_000).forEach { keyLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(keyLength = keyLength, invitationKeyLength = keyLength))

            assertNull(config, "key length $keyLength")
            assertEquals(
                listOf(
                    "advanced.hash.key-length" to "config.advanced.hash.invalid_key_length",
                    "advanced.invitation.hash.key-length" to "config.advanced.hash.invalid_key_length"
                ),
                ctx.errors.map { it.key to it.messageId },
                "key length $keyLength"
            )
            ctx.errors.forEach {
                assertEquals(
                    mapOf("min" to 1, "max" to AdvancedConfigValidator.MAX_HASH_KEY_LENGTH),
                    it.values,
                    "key length $keyLength"
                )
            }
        }
    }

    @Test
    fun `validate - Keep an invitation token length from one byte to the maximum`() {
        listOf(1, AdvancedConfigValidator.MAX_INVITATION_TOKEN_LENGTH).forEach { tokenLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(invitationTokenLength = tokenLength))

            assertNotNull(config, "token length $tokenLength")
            assertEquals(tokenLength, config!!.invitationConfig.tokenLengthInBytes, "token length $tokenLength")
        }
    }

    @Test
    fun `validate - Refuse an invitation token length below one byte or above the maximum`() {
        listOf(0, -1, AdvancedConfigValidator.MAX_INVITATION_TOKEN_LENGTH + 1, 4000).forEach { tokenLength ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(invitationTokenLength = tokenLength))

            assertNull(config, "token length $tokenLength")
            assertEquals(
                listOf("advanced.invitation.token-length" to "config.advanced.invitation.invalid_token_length"),
                ctx.errors.map { it.key to it.messageId },
                "token length $tokenLength"
            )
            assertEquals(
                mapOf("min" to 1, "max" to AdvancedConfigValidator.MAX_INVITATION_TOKEN_LENGTH),
                ctx.errors.single().values,
                "token length $tokenLength"
            )
        }
    }

    @Test
    fun `validate - Keep a block size from one to the maximum`() {
        listOf(1, AdvancedConfigValidator.MAX_HASH_BLOCK_SIZE).forEach { blockSize ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(blockSize = blockSize))

            assertNotNull(config, "block size $blockSize")
            assertEquals(blockSize, config!!.hashConfig.blockSize, "block size $blockSize")
        }
    }

    @Test
    fun `validate - Refuse a block size below one or above the maximum, and leave the parallelization unchecked`() {
        listOf(0, -1, AdvancedConfigValidator.MAX_HASH_BLOCK_SIZE + 1, 8000).forEach { blockSize ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(blockSize = blockSize))

            assertNull(config, "block size $blockSize")
            assertEquals(
                listOf(
                    "advanced.hash.block-size" to "config.advanced.hash.invalid_block_size",
                    "advanced.invitation.hash.block-size" to "config.advanced.hash.invalid_block_size"
                ),
                ctx.errors.map { it.key to it.messageId },
                "block size $blockSize"
            )
            ctx.errors.forEach {
                assertEquals(
                    mapOf("min" to 1, "max" to AdvancedConfigValidator.MAX_HASH_BLOCK_SIZE),
                    it.values,
                    "block size $blockSize"
                )
            }
        }
    }

    @Test
    fun `validate - Keep a parallelization parameter up to the most scrypt accepts with the block size`() {
        listOf(1, 128, Int.MAX_VALUE / (128 * 8 * 8)).forEach { parallelizationParameter ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(
                ctx,
                parsedConfig(blockSize = 8, parallelizationParameter = parallelizationParameter)
            )

            assertNotNull(config, "parallelization parameter $parallelizationParameter")
            assertEquals(
                parallelizationParameter,
                config!!.hashConfig.parallelizationParameter,
                "parallelization parameter $parallelizationParameter"
            )
        }
    }

    @Test
    fun `validate - Refuse a parallelization parameter past the most scrypt accepts with the block size`() {
        val ctx = ConfigParsingContext()

        val config = validator.validate(
            ctx,
            parsedConfig(blockSize = 512, parallelizationParameter = Int.MAX_VALUE / (128 * 512 * 8) + 1)
        )

        assertNull(config)
        assertEquals(
            listOf(
                "advanced.hash.parallelization-parameter" to
                    "config.advanced.hash.invalid_parallelization_parameter",
                "advanced.invitation.hash.parallelization-parameter" to
                    "config.advanced.hash.invalid_parallelization_parameter"
            ),
            ctx.errors.map { it.key to it.messageId }
        )
        ctx.errors.forEach {
            assertEquals(mapOf("min" to 1, "max" to Int.MAX_VALUE / (128 * 512 * 8)), it.values, it.key)
        }
    }

    @Test
    fun `validate - Keep a validation code length from one to the maximum`() {
        listOf(1, AdvancedConfigValidator.MAX_VALIDATION_CODE_LENGTH).forEach { length ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(validationCodeLength = length))

            assertNotNull(config, "length $length")
            assertEquals(length, config!!.validationCode.length, "length $length")
        }
    }

    @Test
    fun `validate - Refuse a validation code length below one or above the maximum`() {
        listOf(0, -1, AdvancedConfigValidator.MAX_VALIDATION_CODE_LENGTH + 1, 6_000_000).forEach { length ->
            val ctx = ConfigParsingContext()

            val config = validator.validate(ctx, parsedConfig(validationCodeLength = length))

            assertNull(config, "length $length")
            assertEquals(
                listOf("advanced.validation-code.length" to "config.advanced.validation_code.invalid_length"),
                ctx.errors.map { it.key to it.messageId },
                "length $length"
            )
            assertEquals(
                mapOf("min" to 1, "max" to AdvancedConfigValidator.MAX_VALIDATION_CODE_LENGTH),
                ctx.errors.single().values,
                "length $length"
            )
        }
    }

    private fun parsedConfig(
        pagination: ParsedPaginationConfig = ParsedPaginationConfig(20, 100),
        autoDetect: Boolean = false,
        geoProviders: List<String> = emptyList(),
        geoProvidersAt: List<Pair<Int, String>> = geoProviders.mapIndexed { index, qualifier -> index to qualifier },
        ipHeader: String? = null,
        cityHeader: String? = null,
        knownUserRetention: Duration = Duration.ofDays(180),
        invitationDefaultExpiration: Duration = Duration.ofDays(7),
        invitationMaxExpiration: Duration = Duration.ofDays(30),
        validationCodeExpiration: Duration = Duration.ofMinutes(10),
        validationCodeLength: Int = 6,
        validationCodeResendDelay: Duration? = Duration.ofMinutes(1),
        clientEventsTimeout: Duration = Duration.ofSeconds(5),
        queue: ParsedQueueConfig = shippedQueue,
        databaseCircuitBreaker: ParsedCircuitBreakerConfig = shippedCircuitBreaker(DATABASE_CIRCUIT_BREAKER_KEY),
        saltLength: Int = 256,
        invitationSaltLength: Int = 256,
        keyLength: Int = 32,
        invitationKeyLength: Int = 32,
        blockSize: Int = 8,
        parallelizationParameter: Int = 1,
        invitationTokenLength: Int = 32,
        publicJwtAlgorithm: JwtAlgorithm = JwtAlgorithm.ES256,
        accessJwtAlgorithm: JwtAlgorithm = JwtAlgorithm.ES256,
        privateJwtAlgorithm: JwtAlgorithm = JwtAlgorithm.HS256
    ): ParsedAdvancedConfig {
        val hash = ParsedHashConfig(
            costParameter = 16_384,
            blockSize = blockSize,
            parallelizationParameter = parallelizationParameter,
            saltLength = saltLength,
            keyLength = keyLength
        )
        return ParsedAdvancedConfig(
            keysGenerationStrategy = ConfiguredImplementation(CryptoKeysGenerationStrategy::class, "auto-increment"),
            publicJwtAlgorithm = publicJwtAlgorithm,
            accessJwtAlgorithm = accessJwtAlgorithm,
            privateJwtAlgorithm = privateJwtAlgorithm,
            hash = hash,
            invitation = ParsedInvitationConfig(
                tokenLength = invitationTokenLength,
                defaultExpiration = invitationDefaultExpiration,
                maxExpiration = invitationMaxExpiration,
                hash = hash.copy(saltLength = invitationSaltLength, keyLength = invitationKeyLength)
            ),
            validationCode = ParsedValidationCodeConfig(
                expiration = validationCodeExpiration,
                length = validationCodeLength,
                resendDelay = validationCodeResendDelay
            ),
            webhookTimeout = Duration.ofSeconds(5),
            clientEventsTimeout = clientEventsTimeout,
            pagination = pagination,
            securityContext = ParsedSecurityContextConfig(
                knownUserRetention = knownUserRetention,
                ip = ParsedSecurityContextIpConfig(provider = null, header = ipHeader),
                geo = ParsedSecurityContextGeoConfig(
                    autoDetect = autoDetect,
                    providers = geoProvidersAt.map { (index, qualifier) ->
                        ParsedGeoProvider(index, ConfiguredImplementation(GeoProvider::class, qualifier))
                    },
                    headers = ParsedSecurityContextGeoHeaders(
                        countryCode = null,
                        regionCode = null,
                        region = null,
                        city = cityHeader,
                        postalCode = null,
                        timeZone = null
                    )
                )
            ),
            queue = queue,
            circuitBreakers = ParsedCircuitBreakersConfig(
                database = databaseCircuitBreaker,
                providers = shippedCircuitBreaker(PROVIDERS_CIRCUIT_BREAKER_KEY),
                receivers = shippedCircuitBreaker(RECEIVERS_CIRCUIT_BREAKER_KEY)
            )
        )
    }

    private fun shippedCircuitBreaker(key: String) = ParsedCircuitBreakerConfig(key, 5, Duration.ofSeconds(30))

    private val shippedQueue = ParsedQueueConfig(
        pollInterval = Duration.ofSeconds(5),
        batchSize = 50,
        shutdownGrace = Duration.ofSeconds(5),
        retryFirstDelay = Duration.ofSeconds(10),
        retryMaxDelay = Duration.ofMinutes(2)
    )
}
