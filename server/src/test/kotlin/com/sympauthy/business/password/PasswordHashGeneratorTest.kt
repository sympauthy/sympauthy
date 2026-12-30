package com.sympauthy.business.password

import com.sympauthy.config.advanced.EnabledAdvancedConfig
import com.sympauthy.config.advanced.HashConfig
import com.sympauthy.platform.telemetry.AuthenticationMetrics
import com.sympauthy.platform.telemetry.CustomSpanTracer
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.bouncycastle.crypto.generators.SCrypt
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.concurrent.Executors

@ExtendWith(MockKExtension::class)
class PasswordHashGeneratorTest {

    @Suppress("unused")
    private val executorService = Executors.newSingleThreadExecutor()

    @MockK
    lateinit var advancedConfig: EnabledAdvancedConfig

    @SpyK
    var authenticationMetrics = AuthenticationMetrics(OpenTelemetry.noop())

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var generator: PasswordHashGenerator

    @Test
    fun `hash - Answer a hash of the length the configuration asks for`() = runTest {
        every { advancedConfig.hashConfig } returns HashConfig(
            costParameter = 1024,
            blockSize = 8,
            parallelizationParameter = 1,
            saltLengthInBytes = 0,
            keyLengthInBytes = 32
        )

        val hash = generator.hash(
            normalizedPasswordOf("password"),
            "test".toByteArray(Charsets.UTF_16),
            PasswordHashGenerator.VERIFY
        )

        assertEquals(32, hash.size)
    }

    @Test
    fun `hash - Hash the UTF-16 bytes behind a byte order mark that every stored hash was taken over`() = runTest {
        val hashConfig = HashConfig(
            costParameter = 1024,
            blockSize = 8,
            parallelizationParameter = 1,
            saltLengthInBytes = 0,
            keyLengthInBytes = 32
        )
        every { advancedConfig.hashConfig } returns hashConfig
        val password = "crème\uD83D\uDE00"
        val salt = "test".toByteArray(Charsets.UTF_16)

        val hash = generator.hash(normalizedPasswordOf(password), salt, PasswordHashGenerator.VERIFY)

        val expected = SCrypt.generate(
            password.toByteArray(Charsets.UTF_16),
            salt,
            hashConfig.costParameter,
            hashConfig.blockSize,
            hashConfig.parallelizationParameter,
            hashConfig.keyLengthInBytes
        )
        assertArrayEquals(expected, hash)
    }
}
