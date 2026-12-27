package com.sympauthy.business.client

import com.sympauthy.business.exception.BusinessException
import io.micronaut.http.HttpStatus
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class ClientRedirectUriManagerTest {

    private val manager = ClientRedirectUriManager()

    @Test
    fun `parseRequestedRedirectUri - Throw when redirect_uri is null`() {
        val client = mockk<Client>()
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, null)
        }
        assertEquals("client.redirect_uri.missing", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Throw when redirect_uri is blank`() {
        val client = mockk<Client>()
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "   ")
        }
        assertEquals("client.redirect_uri.missing", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Throw when redirect_uri is not a valid URI`() {
        val client = mockk<Client> { every { allowedRedirectUris } returns emptyList() }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "://not-valid")
        }
        assertEquals("client.redirect_uri.invalid", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Throw when redirect_uri is not in allowedRedirectUris`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://allowed.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://other.com/callback")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Accept redirect_uri matching an allowed URI exactly`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://example.com/callback")
        }
        val result = manager.parseRequestedRedirectUri(client, "https://example.com/callback")
        assertEquals(URI("https://example.com/callback"), result)
    }

    @Test
    fun `parseRequestedRedirectUri - Reject redirect_uri with different path`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://example.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://example.com/other-path")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Reject redirect_uri with extra query params`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://example.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://example.com/callback?extra=param")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Reject redirect_uri with different case in scheme`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://example.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "HTTPS://example.com/callback")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Reject redirect_uri with different case in host`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://example.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://Example.com/callback")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Surface a non-recoverable error`() {
        val client = mockk<Client> {
            every { allowedRedirectUris } returns listOf("https://allowed.com/callback")
        }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://other.com/callback")
        }
        assertFalse(
            exception.recoverable,
            "the authorize flow keeps a non-recoverable error, which fails the session rather " +
                    "than answering the caller"
        )
    }

    @Test
    fun `parseRequestedRedirectUri - Refuse a URI declared only as a return URI`() {
        val client = returnClient(allowedRedirectUris = listOf("https://example.com/callback"))
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "https://example.com/account")
        }
        assertEquals("client.redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedReturnState - Answer null for a blank value and the value otherwise`() {
        assertNull(manager.parseRequestedReturnState(null))
        assertNull(manager.parseRequestedReturnState(" "))
        assertEquals("xyz", manager.parseRequestedReturnState("xyz"))
        assertEquals("a".repeat(512), manager.parseRequestedReturnState("a".repeat(512)))
    }

    @Test
    fun `parseRequestedReturnState - Refuse a value longer than the limit`() {
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnState("a".repeat(513))
        }
        assertEquals("client.return_state.too_long", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `parseRequestedReturnState - Refuse a value holding a NUL character`() {
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnState("a\u0000b")
        }
        assertEquals("client.return_state.invalid_character", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `parseRequestedRedirectState - Keep a value holding a NUL character, since it is only sent back`() {
        assertEquals("a\u0000b", manager.parseRequestedRedirectState("a\u0000b"))
    }

    @Test
    fun `parseRequestedReturnUri - Answer the client return URI when the request names none`() {
        val client = returnClient()

        assertEquals(URI("https://example.com/account"), manager.parseRequestedReturnUri(client, null))
        assertEquals(URI("https://example.com/account"), manager.parseRequestedReturnUri(client, "  "))
    }

    @Test
    fun `parseRequestedReturnUri - Accept the client return URI and its allowed return URIs`() {
        val client = returnClient(allowedReturnUris = listOf("myapp://account"))

        assertEquals(
            URI("https://example.com/account"),
            manager.parseRequestedReturnUri(client, "https://example.com/account")
        )
        assertEquals(URI("myapp://account"), manager.parseRequestedReturnUri(client, "myapp://account"))
    }

    @Test
    fun `parseRequestedReturnUri - Accept an allowed return URI when the client declares no return URI`() {
        val client = returnClient(returnUri = null, allowedReturnUris = listOf("myapp://account"))

        assertEquals(URI("myapp://account"), manager.parseRequestedReturnUri(client, "myapp://account"))
    }

    @Test
    fun `parseRequestedReturnUri - Refuse with missing when neither the request nor the client names one`() {
        val client = returnClient(returnUri = null)
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnUri(client, null)
        }
        assertEquals("client.return_uri.missing", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `parseRequestedReturnUri - Refuse with invalid a URI that cannot be read`() {
        val client = returnClient()
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnUri(client, "://not-valid")
        }
        assertEquals("client.return_uri.invalid", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `parseRequestedReturnUri - Refuse a URI declared only as a redirect URI`() {
        val client = returnClient(allowedRedirectUris = listOf("https://example.com/callback"))
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnUri(client, "https://example.com/callback")
        }
        assertEquals("client.return_uri.not_allowed", exception.detailsId)
        assertTrue(exception.recoverable)
    }

    @Test
    fun `parseRequestedPostLogoutRedirectUri - Accept an allowed post-logout redirect URI`() {
        val client = postLogoutClient()

        assertEquals(
            URI("https://example.com/signed-out"),
            manager.parseRequestedPostLogoutRedirectUri(client, "https://example.com/signed-out")
        )
    }

    @Test
    fun `parseRequestedPostLogoutRedirectUri - Refuse with missing when the request names none`() {
        val client = postLogoutClient()
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedPostLogoutRedirectUri(client, " ")
        }
        assertEquals("client.post_logout_redirect_uri.missing", exception.detailsId)
    }

    @Test
    fun `parseRequestedPostLogoutRedirectUri - Refuse with invalid a URI that cannot be read`() {
        val client = postLogoutClient()
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedPostLogoutRedirectUri(client, "://not-valid")
        }
        assertEquals("client.post_logout_redirect_uri.invalid", exception.detailsId)
    }

    @Test
    fun `parseRequestedPostLogoutRedirectUri - Refuse a URI declared only as a redirect URI`() {
        val client = postLogoutClient(allowedRedirectUris = listOf("https://example.com/callback"))
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedPostLogoutRedirectUri(client, "https://example.com/callback")
        }
        assertEquals("client.post_logout_redirect_uri.not_allowed", exception.detailsId)
    }

    @Test
    fun `parseRequestedRedirectUri - Refuse an unparsable URI with its value, its message and its cause`() {
        val client = mockk<Client> { every { allowedRedirectUris } returns emptyList() }
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedRedirectUri(client, "://not-valid")
        }
        assertEquals("description.client.redirect_uri.invalid", exception.descriptionId)
        assertNull(exception.recommendedStatus)
        assertEquals("://not-valid", exception.values["redirect_uri"])
        assertTrue(exception.values.containsKey("message"))
        assertTrue(exception.cause is java.net.URISyntaxException)
    }

    @Test
    fun `parseRequestedReturnUri - Refuse an undeclared URI as a recoverable 400 naming it`() {
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedReturnUri(returnClient(), "https://elsewhere.example.com")
        }
        assertEquals("description.client.return_uri.not_allowed", exception.descriptionId)
        assertEquals(HttpStatus.BAD_REQUEST, exception.recommendedStatus)
        assertEquals(mapOf("return_uri" to "https://elsewhere.example.com"), exception.values)
    }

    @Test
    fun `parseRequestedPostLogoutRedirectUri - Refuse an undeclared URI as a non-recoverable 400 naming it`() {
        val exception = assertThrows<BusinessException> {
            manager.parseRequestedPostLogoutRedirectUri(postLogoutClient(), "https://elsewhere.example.com")
        }
        assertFalse(exception.recoverable)
        assertNull(exception.descriptionId)
        assertEquals(HttpStatus.BAD_REQUEST, exception.recommendedStatus)
        assertEquals(
            mapOf("post_logout_redirect_uri" to "https://elsewhere.example.com", "clientId" to "app"),
            exception.values
        )
    }

    private fun postLogoutClient(
        allowedRedirectUris: List<String> = emptyList()
    ) = mockk<Client> {
        every { id } returns "app"
        every { allowedPostLogoutRedirectUris } returns listOf("https://example.com/signed-out")
        every { this@mockk.allowedRedirectUris } returns allowedRedirectUris
    }

    private fun returnClient(
        returnUri: String? = "https://example.com/account",
        allowedReturnUris: List<String> = emptyList(),
        allowedRedirectUris: List<String> = emptyList()
    ) = mockk<Client> {
        every { id } returns "app"
        every { this@mockk.returnUri } returns returnUri
        every { this@mockk.allowedReturnUris } returns allowedReturnUris
        every { this@mockk.allowedRedirectUris } returns allowedRedirectUris
    }

    @Test
    fun `matchesAllowedRedirectUri - Allow different port on 127_0_0_1 loopback`() {
        val result = manager.matchesAllowedRedirectUri(
            "http://127.0.0.1:12345/callback",
            listOf("http://127.0.0.1:8080/callback")
        )
        assertTrue(result)
    }

    @Test
    fun `matchesAllowedRedirectUri - Allow different port on IPv6 loopback`() {
        val result = manager.matchesAllowedRedirectUri(
            "http://[::1]:12345/callback",
            listOf("http://[::1]:8080/callback")
        )
        assertTrue(result)
    }

    @Test
    fun `matchesAllowedRedirectUri - Reject different port on localhost`() {
        val result = manager.matchesAllowedRedirectUri(
            "http://localhost:12345/callback",
            listOf("http://localhost:8080/callback")
        )
        assertFalse(result)
    }

    @Test
    fun `matchesAllowedRedirectUri - Reject loopback with different path`() {
        val result = manager.matchesAllowedRedirectUri(
            "http://127.0.0.1:12345/other",
            listOf("http://127.0.0.1:8080/callback")
        )
        assertFalse(result)
    }

    @Test
    fun `matchesAllowedRedirectUri - Reject cross-family loopback mismatch`() {
        val result = manager.matchesAllowedRedirectUri(
            "http://127.0.0.1:12345/callback",
            listOf("http://[::1]:8080/callback")
        )
        assertFalse(result)
    }

    @Test
    fun `matchesAllowedRedirectUri - Reject loopback flexibility for custom scheme`() {
        val result = manager.matchesAllowedRedirectUri(
            "myapp://127.0.0.1:12345/callback",
            listOf("myapp://127.0.0.1:8080/callback")
        )
        assertFalse(result)
    }
}
