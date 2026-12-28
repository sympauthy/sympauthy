package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParser
import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.ssl.EnabledSslConfig
import com.sympauthy.config.ssl.TlsTermination
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.URI

class UrlsConfigFactoryTest {

    private fun provide(root: String?, termination: TlsTermination = TlsTermination.PROXY): UrlsConfig =
        UrlsConfigFactory(UrlsConfigParser(ConfigParser()), UrlsConfigValidator()).provideUrlsConfig(
            object : UrlsConfigurationProperties {
                override val root = root
            },
            EnabledSslConfig(termination, https = null)
        )

    @Test
    fun `provideUrlsConfig - Keep the root read where it is refused as http`() {
        val config = assertInstanceOf(DisabledUrlsConfig::class.java, provide("http://auth.example.com"))

        assertEquals(
            listOf("urls.root" to "config.urls.root_not_https"),
            config.configurationErrors!!.filterIsInstance<ConfigurationException>().map { it.key to it.messageId }
        )
        assertEquals(URI.create("http://auth.example.com"), config.rootOrNull())
    }

    @Test
    fun `rootOrNull - Answer the root of an enabled configuration, and null where none was read`() {
        assertEquals(URI.create("https://auth.example.com"), provide("https://auth.example.com").rootOrNull())
        assertNull(provide("/relative").rootOrNull())
        assertNull(DisabledUrlsConfig(listOf(configExceptionOf("urls.root", "config.missing"))).rootOrNull())
    }
}
