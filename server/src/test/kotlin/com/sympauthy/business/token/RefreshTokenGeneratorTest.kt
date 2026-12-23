package com.sympauthy.business.token

import com.sympauthy.business.client.Client
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.config.auth.TokenConfig
import com.sympauthy.data.token.AuthenticationTokenRepository
import com.sympauthy.platform.telemetry.CustomSpanTracer
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class RefreshTokenGeneratorTest {

    @MockK
    lateinit var jwtManager: JwtManager

    @MockK
    lateinit var tokenRepository: AuthenticationTokenRepository

    @MockK
    lateinit var tokenMapper: EncodedAuthenticationTokenMapper

    @MockK
    lateinit var authConfig: EnabledAuthConfig

    @SpyK
    var customSpanTracer = CustomSpanTracer(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var generator: RefreshTokenGenerator

    @Test
    fun `canIssueRefreshToken - Refuse every client while the configuration issues no refresh token`() {
        every { authConfig.token } returns mockk<TokenConfig> { every { refreshEnabled } returns false }
        // No grant type is stubbed on the client: the configuration alone decides.
        val client = mockk<Client>()

        assertFalse(generator.canIssueRefreshToken(client))
    }
}
