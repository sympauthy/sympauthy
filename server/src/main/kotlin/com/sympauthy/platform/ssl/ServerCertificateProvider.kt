package com.sympauthy.platform.ssl

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ConfigReadiness
import com.sympauthy.config.ssl.EnabledSslConfig
import com.sympauthy.config.ssl.HttpsConfig
import com.sympauthy.config.ssl.SslConfig
import com.sympauthy.config.ssl.SslConfigParser
import com.sympauthy.config.ssl.SslConfigValidator
import com.sympauthy.platform.getKeyAndLocalizedMessage
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionDeclarer
import com.sympauthy.platform.health.ConditionMonitor
import com.sympauthy.platform.log.loggerForClass
import com.sympauthy.platform.server.BackgroundScope
import com.sympauthy.platform.server.ErrorMessages
import io.micronaut.context.MessageSource
import io.micronaut.discovery.event.ServiceReadyEvent
import io.micronaut.http.ssl.CertificateProvider
import io.micronaut.runtime.event.annotation.EventListener
import io.reactivex.rxjava3.processors.BehaviorProcessor
import jakarta.inject.Inject
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.reactivestreams.Publisher
import java.security.KeyStore

/**
 * The certificate the server answers HTTPS with, published to the listener `ConfiguredServerSslBuilder` names it to:
 * every certificate it publishes serves the connections opened from then on, and a connection already open keeps
 * the one it was opened with.
 *
 * It publishes the pair read at startup, or a self-signed one where HTTPS is on and the configured pair could not be
 * read. Once the server is ready, it reads the configured files again every `server.ssl.refresh-interval`, through
 * the parser and the validator that read them at startup, and publishes what it read where it differs from what it
 * serves. A reload that fails a check keeps the certificate served, and is a failure of [Condition.Certificate].
 * `docs/design/ssl.md` is the design this implements.
 *
 * The reload is launched in [BackgroundScope], which installs no handler, so it reports its own failures.
 */
@Singleton
@Named(ServerCertificateProvider.NAME)
class ServerCertificateProvider(
    @Inject private val uncheckedSslConfig: SslConfig,
    @Inject private val sslParser: SslConfigParser,
    @Inject private val sslValidator: SslConfigValidator,
    @Inject private val configReadiness: ConfigReadiness,
    @Inject private val conditionMonitor: ConditionMonitor,
    @Inject private val backgroundScope: BackgroundScope,
    @param:ErrorMessages @Inject private val messageSource: MessageSource
) : CertificateProvider, ConditionDeclarer {

    private val logger = loggerForClass()

    /**
     * The pair served now, or null where HTTPS is off. Only the reload replaces it.
     */
    @Volatile
    internal var served: CertificatePair? = when {
        !uncheckedSslConfig.isHttps -> null
        else -> uncheckedSslConfig.certificatePair ?: CertificatePair.selfSigned()
    }
        private set

    /**
     * Replays the key store last published to whoever subscribes, at once and on the subscribing thread, so that
     * the listener has a certificate from the moment it binds.
     */
    private val keyStores: BehaviorProcessor<KeyStore> = served
        ?.let { BehaviorProcessor.createDefault(it.toKeyStore()) }
        ?: BehaviorProcessor.create()

    override fun getName(): String = NAME

    override fun getKeyStore(): Publisher<KeyStore> = keyStores

    /**
     * [Condition.Certificate] while the configured certificate is served, and nothing while a self-signed one is:
     * then nothing is read again.
     */
    override suspend fun listDeclared(): List<Condition> =
        if (uncheckedSslConfig.certificatePair != null) listOf(Condition.Certificate) else emptyList()

    /**
     * Start reading the files again once the server is ready, where HTTPS is on.
     */
    @EventListener
    fun startReloading(@Suppress("UNUSED_PARAMETER") event: ServiceReadyEvent) {
        if (!uncheckedSslConfig.isHttps) return
        backgroundScope.launch { reloadUntilStopped() }
    }

    /**
     * Read the files again every `server.ssl.refresh-interval` until cancelled, or not at all where the server
     * reports itself unready.
     *
     * Configuration is read once, so an unready server stays unready until it restarts and serves what it served at
     * startup. That is said once, as `docs/standards/config-layer-code-standard.md` has work that obeys readiness
     * say it.
     */
    internal suspend fun reloadUntilStopped() {
        if (configReadiness.getConfigurationErrors().isNotEmpty()) {
            logger.warn {
                "Certificate: not reading the certificate files again — the configuration has errors and this " +
                    "server reports itself unready. A restart with a corrected configuration puts a renewed " +
                    "certificate in service."
            }
            return
        }
        val https = (uncheckedSslConfig as EnabledSslConfig).https ?: return
        while (currentCoroutineContext().isActive) {
            delay(https.refreshInterval.toMillis())
            try {
                reload(https)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                conditionMonitor.reportFailure(Condition.Certificate, e)
            }
        }
    }

    /**
     * Read the files [https] names, and serve what they hold where it passes every check the startup runs and
     * differs from what is served. A pair that fails a check is reported to [Condition.Certificate] and the
     * certificate served stays.
     */
    internal suspend fun reload(https: HttpsConfig) {
        val ctx = ConfigParsingContext()
        val pair = withContext(Dispatchers.IO) {
            val files = sslParser.parseFiles(ctx, https.certificatePath, https.keyPath)
            sslValidator.validateFiles(ctx, https.certificatePath, https.keyPath, files)
        }
        if (pair == null) {
            conditionMonitor.reportFailure(Condition.Certificate, CertificateReloadException(describe(ctx)))
            return
        }
        val previous = served
        if (previous != null && pair.isSameAs(previous)) {
            conditionMonitor.reportSuccess(Condition.Certificate)
            return
        }
        // Published before it is recorded as served and reported a success, so that a pair failing to publish is
        // read again at the next reload rather than taken for the one served.
        keyStores.onNext(pair.toKeyStore())
        served = pair
        conditionMonitor.reportSuccess(Condition.Certificate)
        if (previous == null || pair.certificate.serialNumber != previous.certificate.serialNumber) {
            logger.debug {
                "Certificate: serving the certificate of serial number " +
                    "${pair.certificate.serialNumber.toString(HEX).uppercase()}, valid until " +
                    "${pair.certificate.notAfter.toInstant()}."
            }
        }
    }

    /**
     * Each error [ctx] holds, as the startup log writes it.
     */
    private fun describe(ctx: ConfigParsingContext): String = ctx.errors
        .map { it.getKeyAndLocalizedMessage(messageSource) }
        .joinToString(" ") { (key, message) -> "$key: $message" }

    companion object {

        /**
         * The name the listener finds this provider by.
         */
        const val NAME = "server"

        private const val HEX = 16
    }
}

/**
 * What a reload of the certificate files failed on, as the startup log would have written it. It carries no stack
 * trace: where it was thrown says nothing the message does not.
 */
class CertificateReloadException(message: String) : RuntimeException(message, null, false, false)
