package com.sympauthy.api.protocol.openid

import com.sympauthy.business.token.manager.LogoutManager
import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

@ExtendWith(MockKExtension::class)
class OpenIdLogoutControllerTest {

    @MockK
    lateinit var logoutManager: LogoutManager

    @InjectMockKs
    lateinit var controller: OpenIdLogoutController

    @Test
    fun `logoutWithGet - Send the browser to the redirect URI with the state`() = runTest {
        coEvery {
            logoutManager.revokeGrantByIdTokenHint(HINT, CLIENT_ID, REDIRECT_URI)
        } returns URI(REDIRECT_URI)

        val response = controller.logoutWithGet(HINT, CLIENT_ID, REDIRECT_URI, "abc", null, null)

        assertEquals(HttpStatus.SEE_OTHER, response.status)
        assertEquals("$REDIRECT_URI&state=abc", response.header(HttpHeaders.LOCATION))
    }

    @Test
    fun `logoutWithGet - Send the browser to the redirect URI alone where no state is sent`() = runTest {
        coEvery { logoutManager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI) } returns URI(REDIRECT_URI)

        val response = controller.logoutWithGet(HINT, null, REDIRECT_URI, " ", null, null)

        assertEquals(REDIRECT_URI, response.header(HttpHeaders.LOCATION))
    }

    @Test
    fun `logoutWithPost - Send the browser to the redirect URI with the state`() = runTest {
        coEvery { logoutManager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI) } returns URI(REDIRECT_URI)

        val response = controller.logoutWithPost(HINT, null, REDIRECT_URI, "abc", "hint", "fr")

        assertEquals(HttpStatus.SEE_OTHER, response.status)
        assertEquals("$REDIRECT_URI&state=abc", response.header(HttpHeaders.LOCATION))
    }

    companion object {
        private const val HINT = "encoded-id-token"
        private const val CLIENT_ID = "app"

        /** Carries a query of its own, which the state is added to rather than replacing. */
        private const val REDIRECT_URI = "https://app.example.com/signed-out?from=app"
    }
}
