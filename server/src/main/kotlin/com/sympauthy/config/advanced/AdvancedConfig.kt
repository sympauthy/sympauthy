package com.sympauthy.config.advanced

import com.sympauthy.business.jwt.JwtAlgorithm
import com.sympauthy.business.key.CryptoKeysGenerationStrategy
import com.sympauthy.business.securitycontext.edge.GeoProvider
import com.sympauthy.business.securitycontext.edge.IpProvider
import com.sympauthy.config.Config
import com.sympauthy.config.ConfiguredImplementation
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.InvalidConfigException
import java.time.Duration

sealed class AdvancedConfig(
    configurationErrors: List<ConfigurationException>? = null
) : Config(configurationErrors)

data class EnabledAdvancedConfig(
    val keysGenerationStrategy: ConfiguredImplementation<CryptoKeysGenerationStrategy>,
    val publicJwtAlgorithm: JwtAlgorithm,
    val accessJwtAlgorithm: JwtAlgorithm,
    /**
     * Algorithm signing the JWTs this server alone verifies (refresh tokens, provider nonces, state
     * tokens), always one with no public key.
     *
     * The provider nonce is rebuilt at callback time and compared to the one sent to the provider,
     * which holds only because an HMAC signs the same payload the same way every time.
     */
    val privateJwtAlgorithm: JwtAlgorithm,
    val hashConfig: HashConfig,
    val invitationConfig: InvitationAdvancedConfig,
    val validationCode: ValidationCodeConfig,
    val authorizationWebhook: AuthorizationWebhookAdvancedConfig,
    val clientEvents: ClientEventsAdvancedConfig,
    val pagination: PaginationConfig,
    val securityContext: SecurityContextConfig,
    val queue: QueueConfig,
    val circuitBreakers: CircuitBreakersConfig,
) : AdvancedConfig()

class DisabledAdvancedConfig(
    configurationErrors: List<ConfigurationException>
) : AdvancedConfig(configurationErrors)

/**
 * Scrypt parameters for hashing secrets (passwords, invitation tokens) before storing them in the database.
 *
 * Each use case (passwords, invitations) has its own [HashConfig] instance so that the cost parameters
 * can be tuned independently.
 */
data class HashConfig(
    val costParameter: Int,
    val blockSize: Int,
    val parallelizationParameter: Int,
    /**
     * Number of random bytes to generate and then use as a salt for the hashing algorithm.
     */
    val saltLengthInBytes: Int,
    /**
     * Number of bytes generated as an output of the hashing algorithm.
     */
    val keyLengthInBytes: Int,
)

data class ValidationCodeConfig(
    val length: Int,
    val resendDelay: Duration?,
    val expiration: Duration,
)

data class InvitationAdvancedConfig(
    /**
     * Number of random bytes to generate for the invitation token (before base64url encoding).
     */
    val tokenLengthInBytes: Int,
    /**
     * Default validity duration when no explicit expiration is provided.
     */
    val defaultExpiration: Duration,
    /**
     * Maximum allowed validity duration.
     */
    val maxExpiration: Duration,
    /**
     * Scrypt hash configuration for invitation token storage.
     */
    val hashConfig: HashConfig,
)

/**
 * Bounds every paged endpoint applies to the page and size query parameters a caller sends.
 *
 * The maximum is what stops a caller asking for a whole collection in one response, so it is a
 * deployment's to raise or lower against the size of the collections it actually holds.
 */
data class PaginationConfig(
    /**
     * Number of items returned when the caller sends no size.
     */
    val defaultSize: Int,
    /**
     * Largest size a caller may ask for.
     */
    val maxSize: Int,
)

/**
 * How the queue delivering what this server promised somebody — a mail today — looks for what is due, and how
 * long it waits between two attempts at one item. `docs/design/delivery.md` is what they bound.
 */
data class QueueConfig(
    /**
     * How often each instance looks for the items that are due.
     */
    val pollInterval: Duration,
    /**
     * The most items one instance holds from its polls at once.
     */
    val batchSize: Int,
    /**
     * How long an instance shutting down lets its attempts under way finish before it hands back what it holds.
     */
    val shutdownGrace: Duration,
    /**
     * How long an item waits after its first attempt ended, each later wait being twice the one before.
     */
    val retryFirstDelay: Duration,
    /**
     * The longest an item waits between two attempts.
     */
    val retryMaxDelay: Duration,
)

/**
 * When a dependency a request waits on stops being called, and for how long, for each kind of dependency that has a
 * circuit breaker. `docs/design/logging.md` says what a breaker does with them.
 */
data class CircuitBreakersConfig(
    val database: CircuitBreakerConfig,
    /**
     * What every provider's breaker opens on, each provider having a breaker of its own.
     */
    val providers: CircuitBreakerConfig,
    /**
     * What every receiver's breaker opens on, each receiver having a breaker of its own.
     */
    val receivers: CircuitBreakerConfig,
) {
    companion object {
        /**
         * The values `application-default.yml` ships, which every breaker runs with while a key under `advanced` is
         * refused.
         *
         * They depart from the rule that a default lives in the `default` environment alone: a refused key leaves
         * the whole domain disabled, and a database without a breaker for as long as the configuration is wrong is
         * the outage the breaker exists to bound.
         */
        val SHIPPED = CircuitBreakerConfig(failureThreshold = 5, openDuration = Duration.ofSeconds(30)).let {
            CircuitBreakersConfig(database = it, providers = it, receivers = it)
        }
    }
}

data class CircuitBreakerConfig(
    /**
     * How many failures in a row open the breaker.
     */
    val failureThreshold: Int,
    /**
     * How long an open breaker refuses every call before it lets one through as a test.
     */
    val openDuration: Duration,
)

data class AuthorizationWebhookAdvancedConfig(
    val timeout: Duration,
)

/**
 * How the events a client receives at a receiver's endpoint are sent: OpenID Connect Back-Channel Logout's logout
 * tokens today.
 */
data class ClientEventsAdvancedConfig(
    /**
     * How long one attempt to a receiver's event endpoint waits for its answer.
     */
    val timeout: Duration,
)

/**
 * Which edges this deployment sits behind, and are therefore believed about where a request came
 * from. `docs/design/security-context.md` says what is believed where nothing is configured.
 */
data class SecurityContextConfig(
    val ip: SecurityContextIpConfig,
    val geo: SecurityContextGeoConfig,
    /**
     * How long a place a known person signs in from is kept, measured from when it was last seen.
     */
    val knownUserRetention: Duration,
)

/**
 * Where the address a request came from is read: one proxy, one header or both, and never a guess.
 */
data class SecurityContextIpConfig(
    /**
     * The proxy nearest this server, or null where the address is the socket peer.
     */
    val provider: ConfiguredImplementation<IpProvider>?,
    /**
     * A header read as it stands, which wins over [provider].
     */
    val header: String?,
)

/**
 * Which edges are believed about where that address is.
 */
data class SecurityContextGeoConfig(
    /**
     * Whether every edge publishing a location is read, sorted by the name each is published under,
     * rather than only the ones [providers] names.
     */
    val autoDetect: Boolean,
    /**
     * The edges in the order an operator wrote them, each overriding the fields the ones before it
     * answered.
     */
    val providers: List<ConfiguredImplementation<GeoProvider>>,
    /**
     * The headers a deployment named for itself, which win over every edge.
     */
    val headers: SecurityContextGeoHeadersConfig,
)

/**
 * The header each location field is read from where a deployment named one, and null where the edges
 * answer for it.
 */
data class SecurityContextGeoHeadersConfig(
    val countryCode: String?,
    val regionCode: String?,
    val region: String?,
    val city: String?,
    val postalCode: String?,
    val timeZone: String?,
)

/**
 * The breakers' values, or the shipped ones where this configuration was refused.
 */
val AdvancedConfig.circuitBreakersOrShipped: CircuitBreakersConfig
    get() = (this as? EnabledAdvancedConfig)?.circuitBreakers ?: CircuitBreakersConfig.SHIPPED

fun AdvancedConfig.orThrow(): EnabledAdvancedConfig {
    return when (this) {
        is EnabledAdvancedConfig -> this
        is DisabledAdvancedConfig -> throw InvalidConfigException()
    }
}
