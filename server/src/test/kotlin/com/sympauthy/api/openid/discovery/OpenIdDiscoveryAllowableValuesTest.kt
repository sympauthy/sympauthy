package com.sympauthy.api.openid.discovery

import com.sympauthy.api.allowableValuesOf
import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.Prompt
import com.sympauthy.business.authorization.ResponseType
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.token.DpopManager
import com.sympauthy.platform.wireName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Holds the sets the discovery document publishes to the sets the controller publishes them from.
 */
class OpenIdDiscoveryAllowableValuesTest {

    @Test
    fun `Every response type is published in response_types_supported`() {
        assertEquals(
            ResponseType.entries.map { it.wireName }.toSet(),
            allowableValuesOf(OpenIdConfigurationResource::class, "responseTypesSupported").toSet()
        )
    }

    @Test
    fun `Every grant type is published in grant_types_supported`() {
        assertEquals(
            GrantType.entries.map { it.wireName }.toSet(),
            allowableValuesOf(OpenIdConfigurationResource::class, "grantTypesSupported").toSet()
        )
    }

    @Test
    fun `Every code challenge method is published in code_challenge_methods_supported`() {
        assertEquals(
            CodeChallengeMethod.entries.map { it.value }.toSet(),
            allowableValuesOf(OpenIdConfigurationResource::class, "codeChallengeMethodsSupported").toSet()
        )
    }

    @Test
    fun `Every prompt value is published in prompt_values_supported`() {
        assertEquals(
            Prompt.entries.map { it.wireName }.toSet(),
            allowableValuesOf(OpenIdConfigurationResource::class, "promptValuesSupported").toSet()
        )
    }

    @Test
    fun `Every DPoP algorithm is published in dpop_signing_alg_values_supported`() {
        assertEquals(
            DpopManager.SUPPORTED_ALGORITHMS,
            allowableValuesOf(OpenIdConfigurationResource::class, "dpopSigningAlgValuesSupported").toSet()
        )
    }
}
