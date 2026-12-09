package com.sympauthy.api.openid

import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UserInfoResourceTest {

    private val objectMapper = ObjectMapper.getDefault()

    @Test
    fun `A claim is serialized beside the declared members, as the type it holds`() {
        val document = mapOf("work" to "ada@example.com")
        val resource = userInfo(claims = mapOf("email" to document, "email_verified" to false))

        val serialized = serialize(resource)

        assertEquals(document, serialized["email"])
        assertEquals(false, serialized["email_verified"])
        assertEquals(SUB, serialized["sub"])
    }

    @Test
    fun `A resource carrying no claim serializes the declared members alone`() {
        val resource = userInfo(claims = emptyMap())

        val serialized = serialize(resource)

        assertEquals(setOf("sub"), serialized.keys)
    }

    @Suppress("UNCHECKED_CAST")
    private fun serialize(resource: UserInfoResource): Map<String, Any> =
        objectMapper.readValue(objectMapper.writeValueAsString(resource), Map::class.java) as Map<String, Any>

    private fun userInfo(claims: Map<String, Any>) = UserInfoResource(
        sub = SUB,
        updatedAt = null,
        claims = claims
    )

    private companion object {
        const val SUB = "07b1d3f0-0e08-4c2f-9c4a-6a4b3f9f9b44"
    }
}
