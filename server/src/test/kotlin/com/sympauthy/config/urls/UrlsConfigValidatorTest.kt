package com.sympauthy.config.urls

import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.ssl.TlsTermination
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.URI

class UrlsConfigValidatorTest {

    private val validator = UrlsConfigValidator()

    private fun validate(root: String, termination: TlsTermination): List<Triple<String, String, Map<String, Any>>> {
        val ctx = ConfigParsingContext()
        validator.validate(ctx, ParsedUrlsConfig(URI(root)), termination)
        return ctx.errors.map { Triple(it.key, it.messageId, it.values) }
    }

    @Test
    fun `validate - Refuse an http root where TLS ends at the server or at a proxy, whatever its host`() {
        listOf(TlsTermination.SERVER, TlsTermination.PROXY).forEach { termination ->
            listOf("http://auth.example.com", "http://localhost:8080").forEach { root ->
                assertEquals(
                    listOf(Triple("urls.root", "config.urls.root_not_https", mapOf("root" to root))),
                    validate(root, termination),
                    "$root under $termination"
                )
            }
        }
    }

    @Test
    fun `validate - Accept an http root where TLS ends nowhere, and an https root wherever it ends`() {
        assertEquals(emptyList<Any>(), validate("http://localhost:8080", TlsTermination.NONE))
        TlsTermination.entries.forEach { termination ->
            assertEquals(emptyList<Any>(), validate("https://auth.example.com", termination), "under $termination")
        }
    }
}
