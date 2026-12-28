package com.sympauthy.platform.database

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.r2dbc.proxy.ProxyConnectionFactory
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.proxy.core.BindInfo
import io.r2dbc.proxy.core.BoundValue
import io.r2dbc.proxy.listener.BindParameterConverter.BindOperation
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.Parameters
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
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
        listOf("a", Parameters.`in`("a"), arrayOf("a", "b"), 1, null).forEach { value ->
            val operation = mockk<BindOperation>(relaxed = true)

            StorableTextBindParameterConverter.onBind(bindInfoOf(value), mockk(), operation)

            verify(exactly = 1) { operation.proceed() }
        }
    }

    @Test
    fun `onBind - Refuse a text holding a NUL character, alone, as a parameter or in an array`() {
        listOf("a\u0000b", Parameters.`in`("a\u0000b"), arrayOf("a", "a\u0000b")).forEach { value ->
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

    private fun bindInfoOf(value: Any?) = mockk<BindInfo> {
        every { binding.boundValue } returns
            if (value == null) BoundValue.nullValue(String::class.java) else BoundValue.value(value)
    }
}
