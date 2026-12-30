package com.sympauthy.business.password

import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.platform.server.Computation
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.CustomSpanTracer
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.SCrypt
import java.nio.CharBuffer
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
                        encode(password),
                        salt,
                        config.costParameter,
                        config.blockSize,
                        config.parallelizationParameter,
                        config.keyLengthInBytes
                    )
                }
            }
        }

    /**
     * Encode [password] in UTF-16, big-endian behind a byte order mark, the bytes every stored hash was taken over.
     *
     * The encoder throws on a surrogate that is not half of a pair, where `String.toByteArray` would put U+FFFD in its
     * place and let every password differing from it only there match one hash. [NormalizedPassword.of] refuses
     * such a password, so a throw here is a password that skipped it.
     */
    private fun encode(password: NormalizedPassword): ByteArray {
        val buffer = Charsets.UTF_16.newEncoder().encode(CharBuffer.wrap(password.value))
        return ByteArray(buffer.remaining()).also(buffer::get)
    }

    companion object {
        /** A hash of a password being set. */
        const val CREATE = "create"

        /** A hash of a password being checked against one stored. */
        const val VERIFY = "verify"
    }
}
