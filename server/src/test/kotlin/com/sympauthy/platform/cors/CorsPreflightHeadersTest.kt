package com.sympauthy.platform.cors

import com.sympauthy.config.cors.DisabledCorsConfig
import com.sympauthy.config.cors.EnabledCorsConfig
import com.sympauthy.platform.cors.CorsPreflightHeaders.Companion.mergeAllowedHeaders
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CorsPreflightHeadersTest {

    @Test
    fun `mergeAllowedHeaders - Advertise the mandatory headers when nothing is configured`() {
        assertEquals("Content-Type, Authorization, DPoP", mergeAllowedHeaders(emptyList()))
    }

    @Test
    fun `mergeAllowedHeaders - Append the configured headers after the mandatory ones`() {
        assertEquals(
            "Content-Type, Authorization, DPoP, X-Requested-With, X-Trace-Id",
            mergeAllowedHeaders(listOf("X-Requested-With", "X-Trace-Id"))
        )
    }

    @Test
    fun `mergeAllowedHeaders - Keep the mandatory casing and position for a configured duplicate`() {
        assertEquals(
            "Content-Type, Authorization, DPoP, X-Foo",
            mergeAllowedHeaders(listOf("content-type", "X-Foo"))
        )
    }

    @Test
    fun `mergeAllowedHeaders - Deduplicate configured headers differing only by case`() {
        assertEquals(
            "Content-Type, Authorization, DPoP, X-Foo",
            mergeAllowedHeaders(listOf("X-Foo", "x-foo"))
        )
    }

    @Test
    fun `mergeAllowedHeaders - Skip blank configured headers`() {
        assertEquals(
            "Content-Type, Authorization, DPoP, X-Foo",
            mergeAllowedHeaders(listOf("   ", "X-Foo"))
        )
    }

    @Test
    fun `allowedHeaders - Expose the merged value of an enabled config`() {
        val headers = CorsPreflightHeaders(EnabledCorsConfig(listOf("X-Requested-With")))

        assertEquals("Content-Type, Authorization, DPoP, X-Requested-With", headers.allowedHeaders)
    }

    @Test
    fun `allowedHeaders - Fall back to the mandatory headers on an invalid config rather than breaking CORS`() {
        val headers = CorsPreflightHeaders(DisabledCorsConfig(emptyList()))

        assertEquals("Content-Type, Authorization, DPoP", headers.allowedHeaders)
    }
}
