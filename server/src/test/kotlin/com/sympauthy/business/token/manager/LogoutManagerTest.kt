package com.sympauthy.business.token.manager

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.business.client.manager.ClientManager
import com.sympauthy.business.client.manager.ClientRedirectUriManager
import com.sympauthy.business.client.model.Client
import com.sympauthy.business.grant.manager.GrantManager
import com.sympauthy.business.grant.model.Grant
import com.sympauthy.business.grant.model.GrantRevokedBy
import com.sympauthy.business.jwt.exception.InvalidJwtException
import com.sympauthy.business.jwt.manager.JwtManager
import com.sympauthy.business.jwt.manager.JwtManager.Companion.PUBLIC_KEY
import com.sympauthy.business.jwt.model.DecodedJwt
import com.sympauthy.business.oauth2.model.OAuth2ErrorCode.INVALID_REQUEST
import com.sympauthy.config.model.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.util.*

@ExtendWith(MockKExtension::class)
class LogoutManagerTest {

    @MockK
    lateinit var jwtManager: JwtManager

    @MockK
    lateinit var clientManager: ClientManager

    @SpyK
    var clientRedirectUriManager = ClientRedirectUriManager()

    @MockK
    lateinit var grantManager: GrantManager

    @MockK
    lateinit var uncheckedAuthConfig: EnabledAuthConfig

    @InjectMockKs
    lateinit var manager: LogoutManager

    private val grantId = UUID.randomUUID()

    @Test
    fun `revokeGrantByIdTokenHint - Revoke the grant the hint names and answer the redirect URI`() = runTest {
        val grant = mockk<Grant>()
        stubHint()
        stubClient(declaringRedirectUri())
        coEvery { grantManager.findByIdOrNull(grantId) } returns grant
        coJustRun { grantManager.revokeGrant(grant, GrantRevokedBy.LOGOUT, null) }

        val redirectUri = manager.revokeGrantByIdTokenHint(HINT, CLIENT_ID, REDIRECT_URI, null)

        assertEquals(URI(REDIRECT_URI), redirectUri)
        coVerify { grantManager.revokeGrant(grant, GrantRevokedBy.LOGOUT, null) }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Answer the redirect URI where the grant is already collected`() = runTest {
        stubHint()
        stubClient(declaringRedirectUri())
        coEvery { grantManager.findByIdOrNull(grantId) } returns null

        assertEquals(URI(REDIRECT_URI), manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null))
        coVerify(exactly = 0) { grantManager.revokeGrant(any(), any(), any()) }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Answer the redirect URI carrying the state`() = runTest {
        stubHint()
        stubClient(declaringRedirectUri())
        coEvery { grantManager.findByIdOrNull(grantId) } returns null

        val redirectUri = manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, "abc")

        assertEquals(URI("$REDIRECT_URI&state=abc"), redirectUri)
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a state too long to carry, revoking nothing`() = runTest {
        stubHint()
        stubClient(declaringRedirectUri())

        assertRefused("client.return_state.too_long") {
            manager.revokeGrantByIdTokenHint(
                HINT, null, REDIRECT_URI, "a".repeat(ClientRedirectUriManager.RETURN_STATE_MAX_LENGTH + 1)
            )
        }
        coVerify(exactly = 0) { grantManager.findByIdOrNull(any()) }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a request without a hint`() = runTest {
        assertRefused("logout.id_token_hint.missing") {
            manager.revokeGrantByIdTokenHint(" ", CLIENT_ID, REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a hint this server did not sign`() = runTest {
        coEvery {
            jwtManager.decodeAndVerify(PUBLIC_KEY, HINT, acceptExpired = true)
        } throws InvalidJwtException("jwt.invalid_signature")

        assertRefused("jwt.invalid_signature") { manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null) }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a hint issued by another issuer`() = runTest {
        stubHint(issuer = "https://elsewhere.example.com")

        assertRefused("logout.id_token_hint.invalid_issuer") {
            manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a hint naming more than one client`() = runTest {
        stubHint(audience = listOf(CLIENT_ID, "other"))

        assertRefused("logout.id_token_hint.invalid_audience") {
            manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a client_id other than the client of the hint`() = runTest {
        stubHint()

        assertRefused("logout.client_id.mismatch") {
            manager.revokeGrantByIdTokenHint(HINT, "other", REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a hint of a client the configuration no longer declares`() = runTest {
        stubHint()
        coEvery { clientManager.findClientByIdOrNull(CLIENT_ID) } returns null

        assertRefused("logout.id_token_hint.unknown_client") {
            manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a hint naming no grant`() = runTest {
        stubHint(sessionId = null)
        stubClient(mockk())

        assertRefused("logout.id_token_hint.missing_sid") {
            manager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, null)
        }
    }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a redirect URI the client does not declare, revoking nothing`() =
        runTest {
            stubHint()
            stubClient(declaringRedirectUri().also { every { it.id } returns CLIENT_ID })

            assertRefused("client.post_logout_redirect_uri.not_allowed") {
                manager.revokeGrantByIdTokenHint(HINT, null, "https://elsewhere.example.com", null)
            }
            coVerify(exactly = 0) { grantManager.findByIdOrNull(any()) }
        }

    @Test
    fun `revokeGrantByIdTokenHint - Refuse a request without a redirect URI`() = runTest {
        stubHint()
        stubClient(mockk())

        assertRefused("client.post_logout_redirect_uri.missing") {
            manager.revokeGrantByIdTokenHint(HINT, null, null, null)
        }
    }

    private fun declaringRedirectUri() = mockk<Client> {
        every { allowedPostLogoutRedirectUris } returns listOf(REDIRECT_URI)
    }

    private fun stubClient(client: Client) {
        coEvery { clientManager.findClientByIdOrNull(CLIENT_ID) } returns client
    }

    private fun stubHint(
        issuer: String = ISSUER,
        audience: List<String> = listOf(CLIENT_ID),
        sessionId: String? = grantId.toString()
    ) {
        every { uncheckedAuthConfig.issuer } returns ISSUER
        coEvery { jwtManager.decodeAndVerify(PUBLIC_KEY, HINT, acceptExpired = true) } returns DecodedJwt(
            id = UUID.randomUUID().toString(),
            subject = "subject",
            keyId = PUBLIC_KEY,
            issuer = issuer,
            audience = audience,
            sessionId = sessionId
        )
    }

    private suspend fun assertRefused(detailsId: String, block: suspend () -> Unit) {
        val exception = assertThrows<OAuth2Exception> { block() }
        assertEquals(INVALID_REQUEST, exception.errorCode)
        assertEquals(detailsId, exception.detailsId)
    }

    companion object {
        private const val ISSUER = "https://auth.example.com"
        private const val CLIENT_ID = "app"
        private const val HINT = "encoded-id-token"
        /** Carries a query of its own, which the state is added to rather than replacing. */
        private const val REDIRECT_URI = "https://app.example.com/signed-out?from=app"
    }
}
