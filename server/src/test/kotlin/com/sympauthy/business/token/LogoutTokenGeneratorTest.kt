package com.sympauthy.business.token

import com.nimbusds.jwt.JWTClaimsSet
import com.sympauthy.business.jwt.JwtManager
import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration

@ExtendWith(MockKExtension::class)
class LogoutTokenGeneratorTest {

    private val jwtManager = mockk<JwtManager>()

    private val generator = LogoutTokenGenerator(jwtManager)

    private val token = QueuedLogoutToken(clientId = "my-app", subject = "subject", sessionId = "grant-id")

    /** Sign [token] as the generator would, answering the claims it set. */
    private suspend fun claimsOfOneToken(): JWTClaimsSet {
        val block = slot<suspend JWTClaimsSet.Builder.() -> Unit>()
        coEvery {
            jwtManager.create(JwtManager.PUBLIC_KEY, mapOf("typ" to LogoutTokenGenerator.TYPE), capture(block))
        } returns "signed"
        generator.generateLogoutToken(token)
        return JWTClaimsSet.Builder().apply { block.captured(this) }.build()
    }

    @Test
    fun `generateLogoutToken - Names the client, the person and the grant, for two minutes`() = runTest {
        val claims = claimsOfOneToken()

        assertEquals(listOf("my-app"), claims.audience)
        assertEquals("subject", claims.subject)
        assertEquals("grant-id", claims.getStringClaim("sid"))
        assertEquals(
            Duration.ofMinutes(2),
            Duration.between(claims.issueTime.toInstant(), claims.expirationTime.toInstant())
        )
    }

    @Test
    fun `generateLogoutToken - Signs each attempt under a jti of its own`() = runTest {
        assertNotEquals(claimsOfOneToken().jwtid, claimsOfOneToken().jwtid)
    }
}
