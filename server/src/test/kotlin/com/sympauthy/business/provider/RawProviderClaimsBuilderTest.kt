package com.sympauthy.business.provider

import com.jayway.jsonpath.JsonPath
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.provider.ProviderUserInfoPathKey.EMAIL_VERIFIED
import com.sympauthy.business.provider.ProviderUserInfoPathKey.NAME
import com.sympauthy.business.provider.ProviderUserInfoPathKey.PICTURE
import com.sympauthy.business.provider.ProviderUserInfoPathKey.STREET_ADDRESS
import com.sympauthy.business.provider.ProviderUserInfoPathKey.SUB
import com.sympauthy.business.provider.ProviderUserInfoPathKey.UPDATED_AT
import com.sympauthy.business.provider.config.ProviderOAuth2Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.URI
import java.time.LocalDateTime

class RawProviderClaimsBuilderTest {

    private val provider = EnabledProvider(
        id = "test-provider",
        name = "Test Provider",
        userInfo = null,
        auth = ProviderOAuth2Config(
            clientId = "client-id",
            clientSecret = "client-secret",
            scopes = null,
            authorizationUri = URI("https://provider.example/authorize"),
            tokenUri = URI("https://provider.example/token")
        )
    )

    private fun build(userInfo: Map<String, Any?>, paths: Map<ProviderUserInfoPathKey, String>): RawProviderClaims {
        val document = JsonPath.parse(userInfo)
        return paths.entries
            .fold(RawProviderClaimsBuilder()) { builder, (pathKey, path) ->
                builder.withUserInfo(document, pathKey, JsonPath.compile(path))
            }
            .build(provider)
    }

    @Test
    fun `withUserInfo - Leave empty a claim the answer leaves out`() {
        val claims = build(
            userInfo = mapOf("id" to "42", "name" to "Ada"),
            paths = mapOf(SUB to "$.id", NAME to "$.name", PICTURE to "$.picture", STREET_ADDRESS to "$.address.street")
        )

        assertEquals("42", claims.subject)
        assertEquals("Ada", claims.name)
        assertNull(claims.picture)
        assertNull(claims.streetAddress)
    }

    @Test
    fun `withUserInfo - Read a number as its text where a string is read`() {
        val claims = build(
            userInfo = mapOf("id" to 42, "name" to "Ada"),
            paths = mapOf(SUB to "$.id", NAME to "$.name")
        )

        assertEquals("42", claims.subject)
    }

    @Test
    fun `withUserInfo - Read updated_at as seconds since the epoch`() {
        val claims = build(
            userInfo = mapOf("id" to "42", "updated_at" to 1_700_000_000),
            paths = mapOf(SUB to "$.id", UPDATED_AT to "$.updated_at")
        )

        assertEquals(LocalDateTime.of(2023, 11, 14, 22, 13, 20), claims.updatedAt)
    }

    @Test
    fun `withUserInfo - Leave empty a boolean claim the answer holds as another type`() {
        val claims = build(
            userInfo = mapOf("id" to "42", "verified" to "yes"),
            paths = mapOf(SUB to "$.id", EMAIL_VERIFIED to "$.verified")
        )

        assertNull(claims.emailVerified)
    }

    @Test
    fun `build - Refuse an answer that leaves out the subject`() {
        val failure = assertThrows<BusinessException> {
            build(userInfo = mapOf("name" to "Ada"), paths = mapOf(SUB to "$.id", NAME to "$.name"))
        }

        assertEquals("provider.user_info.missing_subject", failure.detailsId)
        assertEquals("test-provider", failure.values["providerId"])
    }
}
