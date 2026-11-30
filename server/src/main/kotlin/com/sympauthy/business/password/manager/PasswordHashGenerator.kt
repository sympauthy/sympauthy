package com.sympauthy.business.password.manager

import com.sympauthy.business.password.model.NormalizedPassword
import com.sympauthy.config.model.AdvancedConfig
import com.sympauthy.config.model.orThrow
import com.sympauthy.platform.monitoring.telemetry.manager.AuthenticationMetrics
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import com.sympauthy.platform.server.Computation
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.SCrypt
import java.util.concurrent.ExecutorService

/**
 * Manager in charge of salting and hashing the password.
 */
@Singleton
class PasswordHashGenerator(
    @Inject @param:Computation private val executorService: ExecutorService,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val authenticationMetrics: AuthenticationMetrics,
    @Inject private val customSpanTracer: CustomSpanTracer
) {
    /**
     * As the hashing is quite slow, we isolate them into their own dispatcher to avoid blocking the
     * main dispatchers handling the requests.
     */
    private val coroutineDispatcher = executorService.asCoroutineDispatcher()

    /**
     * Hash [password] with [salt], recorded as a hash for [operation]: [CREATE] or [VERIFY].
     *
     * The span covers the wait for a thread reserved for hashing as well as the hash, which the metric times
     * alone: the wait is what grows while passwords are being guessed.
     */
    suspend fun hash(password: NormalizedPassword, salt: ByteArray, operation: String): ByteArray =
        customSpanTracer.hashPassword(operation) {
            withContext(coroutineDispatcher) {
                authenticationMetrics.measureHash(operation) {
                    val config = uncheckedAdvancedConfig.orThrow().hashConfig
                    SCrypt.generate(
                        password.value.toByteArray(Charsets.UTF_16),
                        salt,
                        config.costParameter,
                        config.blockSize,
                        config.parallelizationParameter,
                        config.keyLengthInBytes
                    )
                }
            }
        }

    companion object {
        /** A hash of a password being set. */
        const val CREATE = "create"

        /** A hash of a password being checked against one stored. */
        const val VERIFY = "verify"
    }
}
