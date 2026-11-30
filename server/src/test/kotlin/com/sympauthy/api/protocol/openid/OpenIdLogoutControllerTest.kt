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
    fun `logoutWithGet - Send the browser where the logout answers`() = runTest {
        coEvery {
            logoutManager.revokeGrantByIdTokenHint(HINT, CLIENT_ID, REDIRECT_URI, "abc")
        } returns URI(LOCATION)

        val response = controller.logoutWithGet(HINT, CLIENT_ID, REDIRECT_URI, "abc", null, null)

        assertEquals(HttpStatus.SEE_OTHER, response.status)
        assertEquals(LOCATION, response.header(HttpHeaders.LOCATION))
    }

    @Test
    fun `logoutWithPost - Send the browser where the logout answers`() = runTest {
        coEvery { logoutManager.revokeGrantByIdTokenHint(HINT, null, REDIRECT_URI, "abc") } returns URI(LOCATION)

        val response = controller.logoutWithPost(HINT, null, REDIRECT_URI, "abc", "hint", "fr")

        assertEquals(HttpStatus.SEE_OTHER, response.status)
        assertEquals(LOCATION, response.header(HttpHeaders.LOCATION))
    }

    companion object {
        private const val HINT = "encoded-id-token"
        private const val CLIENT_ID = "app"
        private const val REDIRECT_URI = "https://app.example.com/signed-out"
        private const val LOCATION = "https://app.example.com/signed-out?state=abc"
    }
}
