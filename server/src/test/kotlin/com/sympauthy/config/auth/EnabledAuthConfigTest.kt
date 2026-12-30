package com.sympauthy.config.auth

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnabledAuthConfigTest {

    private fun authConfig(passwordEnabled: Boolean, identifierClaims: List<String>) = EnabledAuthConfig(
        issuer = "https://auth.example.com",
        token = mockk(),
        authorizationCode = mockk(),
        interactiveFlow = mockk(),
        grant = mockk(),
        identifierClaims = identifierClaims,
        userMergingEnabled = false,
        byPassword = ByPasswordConfig(enabled = passwordEnabled, passwordRules = emptyList())
    )

    @Test
    fun `passwordEnabled - Return true where passwords are enabled and an identifier claim names the login`() {
        assertTrue(authConfig(passwordEnabled = true, identifierClaims = listOf("email")).passwordEnabled)
    }

    @Test
    fun `passwordEnabled - Return false where passwords are disabled`() {
        assertFalse(authConfig(passwordEnabled = false, identifierClaims = listOf("email")).passwordEnabled)
    }

    @Test
    fun `passwordEnabled - Return false where no identifier claim names the login`() {
        assertFalse(authConfig(passwordEnabled = true, identifierClaims = emptyList()).passwordEnabled)
    }
}
