package com.sympauthy.security

import com.sympauthy.api.FLOW_SURFACE
import io.micronaut.http.HttpMethod
import io.micronaut.http.HttpRequest
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.Optional

@ExtendWith(MockKExtension::class)
class StateAuthenticationFetcherTest {

    private val fetcher = StateAuthenticationFetcher()

    @Test
    fun `fetchAuthentication - Authenticate a GET to a flow path by its state param`() = runTest {
        val state = "test-jwt"
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "$FLOW_SURFACE/sign-in"
        every { request.method } returns HttpMethod.GET
        every { request.parameters["state"] } returns state

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(1, result.size)
        assertEquals(state, (result[0] as StateAuthentication).state)
    }

    @Test
    fun `fetchAuthentication - Publish nothing for a GET to a flow path without state`() = runTest {
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "$FLOW_SURFACE/sign-in"
        every { request.method } returns HttpMethod.GET
        every { request.parameters["state"] } returns null

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(0, result.size)
    }

    @Test
    fun `fetchAuthentication - Authenticate a POST to a flow path by its State authorization header`() = runTest {
        val state = "test-jwt"
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "$FLOW_SURFACE/sign-in"
        every { request.method } returns HttpMethod.POST
        every { request.headers.authorization } returns Optional.of("State $state")

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(1, result.size)
        assertEquals(state, (result[0] as StateAuthentication).state)
    }

    @Test
    fun `fetchAuthentication - Publish nothing for a POST to a flow path with a Bearer authorization header`() =
        runTest {
            val request = mockk<HttpRequest<*>>()
            every { request.path } returns "$FLOW_SURFACE/sign-in"
            every { request.method } returns HttpMethod.POST
            every { request.headers.authorization } returns Optional.of("Bearer other-jwt")

            val result = fetcher.fetchAuthentication(request).asFlow().toList()

            assertEquals(0, result.size)
        }

    @Test
    fun `fetchAuthentication - Publish nothing for a POST to a flow path without an Authorization header`() = runTest {
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "$FLOW_SURFACE/sign-in"
        every { request.method } returns HttpMethod.POST
        every { request.headers.authorization } returns Optional.empty()

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(0, result.size)
    }

    @Test
    fun `fetchAuthentication - Publish nothing for a request to a non-flow path`() = runTest {
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "/api/v1/other/endpoint"

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(0, result.size)
    }

    @Test
    fun `fetchAuthentication - Authenticate a PATCH to a flow path by its State authorization header`() = runTest {
        val state = "test-jwt"
        val request = mockk<HttpRequest<*>>()
        every { request.path } returns "$FLOW_SURFACE/context"
        every { request.method } returns HttpMethod.PATCH
        every { request.headers.authorization } returns Optional.of("State $state")

        val result = fetcher.fetchAuthentication(request).asFlow().toList()

        assertEquals(1, result.size)
        assertEquals(state, (result[0] as StateAuthentication).state)
    }

    @Test
    fun `fetchAuthentication - Publish nothing for a PATCH to a flow path with the state only in the query`() =
        runTest {
            val request = mockk<HttpRequest<*>>()
            every { request.path } returns "$FLOW_SURFACE/context"
            every { request.method } returns HttpMethod.PATCH
            every { request.headers.authorization } returns Optional.empty()

            val result = fetcher.fetchAuthentication(request).asFlow().toList()

            assertEquals(0, result.size)
        }
}
