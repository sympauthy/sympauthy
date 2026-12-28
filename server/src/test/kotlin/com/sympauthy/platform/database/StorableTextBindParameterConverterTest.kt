package com.sympauthy.platform.database

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.r2dbc.proxy.ProxyConnectionFactory
import io.r2dbc.proxy.callback.ConnectionHolder
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.proxy.core.BindInfo
import io.r2dbc.proxy.core.BoundValue
import io.r2dbc.proxy.listener.BindParameterConverter.BindOperation
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.Parameters
import io.r2dbc.spi.Wrapped
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StorableTextBindParameterConverterTest {

    @Test
    fun `onCreateStatement - Pass a statement holding no NUL character on unchanged`() {
        assertEquals("SELECT 'a'", StorableTextBindParameterConverter.onCreateStatement("SELECT 'a'", mockk()))
    }

    @Test
    fun `onCreateStatement - Refuse a statement holding a NUL character in its text`() {
        assertThrows<UnstorableTextException> {
            StorableTextBindParameterConverter.onCreateStatement("SELECT 'a\u0000b'", mockk())
        }
    }

    @Test
    fun `onBind - Bind a value holding no NUL character, and null`() {
        listOf("a", Parameters.`in`("a"), arrayOf("a", "b"), listOf("a"), mapOf("a" to "b"), 1, null).forEach { value ->
            val operation = mockk<BindOperation>(relaxed = true)

            StorableTextBindParameterConverter.onBind(bindInfoOf(value), mockk(), operation)

            verify(exactly = 1) { operation.proceed() }
        }
    }

    @Test
    fun `onBind - Refuse a text holding a NUL character, alone, as a parameter or in a container`() {
        listOf(
            "a\u0000b",
            StringBuilder("a\u0000b"),
            Parameters.`in`("a\u0000b"),
            arrayOf("a", "a\u0000b"),
            listOf("a", "a\u0000b"),
            mapOf("a" to "a\u0000b"),
            mapOf("a\u0000b" to "a")
        ).forEach { value ->
            val operation = mockk<BindOperation>(relaxed = true)

            assertThrows<UnstorableTextException> {
                StorableTextBindParameterConverter.onBind(bindInfoOf(value), mockk(), operation)
            }
            verify(exactly = 0) { operation.proceed() }
        }
    }

    @Test
    fun `refuseUnstorableText - Refuse a value bound on what setting the fetch size answered`() = runTest {
        val proxied = ProxyConnectionFactory
            .builder(ConnectionFactories.get("r2dbc:h2:mem:///storable-text-bind-parameter-converter-test"))
            .build()
        (proxied as ProxyConfigHolder).proxyConfig.refuseUnstorableText()
        val connection = proxied.create().awaitFirst()
        try {
            val statement = connection.createStatement("SELECT CONCAT('x', ?)").fetchSize(10)

            assertThrows<UnstorableTextException> { statement.bind(0, "a\u0000b") }
        } finally {
            connection.close().awaitFirstOrNull()
        }
    }

    @Test
    fun `refuseUnstorableText - Keep what the statement proxy unwraps to`() = runTest {
        val driver = ConnectionFactories.get("r2dbc:h2:mem:///storable-text-bind-parameter-converter-unwrap-test")
        val proxied = ProxyConnectionFactory.builder(driver).build()
        (proxied as ProxyConfigHolder).proxyConfig.refuseUnstorableText()
        val connection = proxied.create().awaitFirst()
        try {
            val statement = connection.createStatement("SELECT 1")

            assertSame(proxied.proxyConfig, (statement as ProxyConfigHolder).proxyConfig)
            assertTrue((statement as ConnectionHolder).unwrapConnection() !is ConnectionHolder)
            assertTrue((statement as Wrapped<*>).unwrap() !is Wrapped<*>)
        } finally {
            connection.close().awaitFirstOrNull()
        }
    }

    private fun bindInfoOf(value: Any?) = mockk<BindInfo> {
        every { binding.boundValue } returns
            if (value == null) BoundValue.nullValue(String::class.java) else BoundValue.value(value)
    }
}
