package com.sympauthy.business.sharedsignals

import com.nimbusds.jwt.JWTClaimsSet
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.config.auth.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Instant

@ExtendWith(MockKExtension::class)
class SecurityEventTokenGeneratorTest {

    private val jwtManager = mockk<JwtManager>()

    private val authConfig = EnabledAuthConfig(
        issuer = ISSUER,
        token = mockk(),
        authorizationCode = mockk(),
        interactiveFlow = mockk(),
        grant = mockk(),
        identifierClaims = emptyList(),
        userMergingEnabled = false,
        byPassword = mockk()
    )

    private val generator = SecurityEventTokenGenerator(jwtManager, authConfig)

    private val issueDate = Instant.ofEpochSecond(1_765_000_000)

    /** Sign [event] as the generator would, answering the claims it set. */
    private suspend fun claimsOf(event: QueuedSecurityEvent): JWTClaimsSet {
        val block = slot<suspend JWTClaimsSet.Builder.() -> Unit>()
        coEvery {
            jwtManager.create(JwtManager.PUBLIC_KEY, mapOf("typ" to "secevent+jwt"), capture(block))
        } returns "signed"
        generator.generateSecurityEventToken(event)
        return JWTClaimsSet.Builder().apply { block.captured(this) }.build()
    }

    @Test
    fun `generateSecurityEventToken - Names the person and the session of a session-revoked`() = runTest {
        val claims = claimsOf(
            QueuedSessionRevoked(
                clientId = "my-app", id = "jti", issueDate = issueDate, transactionId = "txn", subject = "sub",
                eventDate = issueDate.minusSeconds(5), initiatingEntity = InitiatingEntity.ADMIN, sessionId = "sid"
            )
        )

        assertEquals("jti", claims.jwtid)
        assertEquals(listOf("my-app"), claims.audience)
        assertEquals(issueDate, claims.issueTime.toInstant())
        assertEquals("txn", claims.getStringClaim("txn"))
        assertNull(claims.subject)
        assertNull(claims.expirationTime)
        assertEquals(
            mapOf(
                "format" to "complex",
                "user" to mapOf("format" to "iss_sub", "iss" to ISSUER, "sub" to "sub"),
                "session" to mapOf("format" to "opaque", "id" to "sid")
            ),
            claims.getJSONObjectClaim("sub_id")
        )
        assertEquals(
            mapOf(
                SecurityEventType.SESSION_REVOKED.uri to mapOf(
                    "event_timestamp" to issueDate.minusSeconds(5).epochSecond,
                    "initiating_entity" to "admin"
                )
            ),
            claims.getJSONObjectClaim("events")
        )
    }

    @Test
    fun `generateSecurityEventToken - Says which credential changed and how`() = runTest {
        val claims = claimsOf(
            QueuedCredentialChange(
                clientId = "my-app", id = "jti", issueDate = issueDate, transactionId = "txn", subject = "sub",
                eventDate = issueDate, initiatingEntity = InitiatingEntity.USER,
                credentialType = CredentialType.PASSWORD, changeType = CredentialChangeType.UPDATE
            )
        )

        assertEquals(
            mapOf("format" to "iss_sub", "iss" to ISSUER, "sub" to "sub"),
            claims.getJSONObjectClaim("sub_id")
        )
        assertEquals(
            mapOf(
                SecurityEventType.CREDENTIAL_CHANGE.uri to mapOf(
                    "event_timestamp" to issueDate.epochSecond,
                    "initiating_entity" to "user",
                    "credential_type" to "password",
                    "change_type" to "update"
                )
            ),
            claims.getJSONObjectClaim("events")
        )
    }

    @Test
    fun `generateSecurityEventToken - Names the stream of a verification event, with its state and no txn`() =
        runTest {
            val claims = claimsOf(QueuedVerification(clientId = "my-app", id = "jti", issueDate = issueDate, "s"))

            assertNull(claims.getClaim("txn"))
            assertEquals(mapOf("format" to "opaque", "id" to "my-app"), claims.getJSONObjectClaim("sub_id"))
            assertEquals(
                mapOf(SecurityEventType.VERIFICATION.uri to mapOf("state" to "s")),
                claims.getJSONObjectClaim("events")
            )
        }

    private companion object {
        const val ISSUER = "https://auth.example.com"
    }
}
