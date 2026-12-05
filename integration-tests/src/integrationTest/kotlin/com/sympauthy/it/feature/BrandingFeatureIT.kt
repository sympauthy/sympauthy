package com.sympauthy.it.feature

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.testcontainers.images.builder.Transferable
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Feature scenario — **a deployment's brand is answered under `/branding` from its configuration, and the
 * browser only ever asks this server for it.**
 *
 * With nothing configured the paths answer SympAuthy's own tokens and marks. A configured colour is written over
 * its default, a configured file is answered as it is, and a configured URL is fetched once and answered from
 * memory, so the host hears nothing as pages are read.
 *
 * No unit test reaches this. Whether the YAML binds to the roles, whether the routes answer anonymously with the
 * headers they set, and whether the tokens and marks are in the native image are what the running server says,
 * and a fetch leaves the container for a host on the machine running the test.
 *
 * Issue: [#200](https://github.com/sympauthy/sympauthy/issues/200), and `docs/design/branding.md`.
 */
@Tag("feature")
class BrandingFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "answers the default brand with nothing configured on {0}")
    @EnumSource(Database::class)
    fun answersSympAuthysBrandWithNothingConfigured(database: Database) {
        withBrandedContainer(database, emptyMap()) { sympauthy ->
            val stylesheet = get(sympauthy, "/branding/tokens.css")
            assertEquals(200, stylesheet.statusCode())
            assertEquals("text/css", stylesheet.headers().firstValue("Content-Type").get())
            assertTrue("--primary:" in stylesheet.body(), "the design system's tokens are in the native image")
            assertTrue("--space-" in stylesheet.body(), "the tokens that cannot be changed are answered too")

            listOf("icon", "logo", "logo-dark").forEach { image ->
                val answer = get(sympauthy, "/branding/$image")
                assertEquals(200, answer.statusCode(), "$image answers anonymously")
                assertTrue(answer.headers().firstValue("Content-Type").get().startsWith("image/"))
                assertTrue(answer.body().isNotEmpty(), "$image is SympAuthy's mark")
                assertEquals(
                    "default-src 'none'; style-src 'unsafe-inline'; sandbox",
                    answer.headers().firstValue("Content-Security-Policy").get(),
                )
                assertEquals("nosniff", answer.headers().firstValue("X-Content-Type-Options").get())
            }

            // A local origin, since the framework refuses any other reaching a server at a local address.
            val brand = get(sympauthy, "/branding/brand.json", "Origin" to "http://localhost:5173")
            assertEquals("*", brand.headers().firstValue("Access-Control-Allow-Origin").get())
            assertTrue(""""dark_mode":"auto"""" in brand.body(), brand.body())

            val etag = stylesheet.headers().firstValue("ETag").get()
            assertEquals("no-cache", stylesheet.headers().firstValue("Cache-Control").get())
            assertEquals(304, get(sympauthy, "/branding/tokens.css", "If-None-Match" to etag).statusCode())

            assertEquals(404, get(sympauthy, "/branding/nothing-here").statusCode())
            assertEquals(405, httpPost("${sympauthy.baseUrl}/branding/logo", "text/plain", "").statusCode())
            assertEquals(200, getAccepting(sympauthy, "/branding/logo", "image/*").statusCode())
            assertEquals(200, getAccepting(sympauthy, "/branding/tokens.css", "text/*").statusCode())
        }
    }

    @ParameterizedTest(name = "writes the configured colours and answers the configured file on {0}")
    @EnumSource(Database::class)
    fun answersTheDeploymentsColoursAndFile(database: Database) {
        val config = uiConfig(
            "display-name" to "Acme",
            "logo" to LOGO_PATH,
            "theme" to mapOf(
                "light" to mapOf("primary" to "#0f766e", "ink-50" to "#111111", "accent" to "#222222"),
                "dark" to mapOf("primary" to "#84c2ba"),
            ),
        )
        withBrandedContainer(database, config) { sympauthy ->
            val stylesheet = get(sympauthy, "/branding/tokens.css").body()
            assertTrue("--primary: #0f766e;" in stylesheet)
            assertTrue("--ink-50: #111111;" in stylesheet, "a role whose key no getter hyphenates to binds")
            assertTrue("--gold: #222222;" in stylesheet)
            assertTrue("--primary-hover:" in stylesheet, "a role left out is still answered")
            assertFalse("--primary-hover: #0f766e;" in stylesheet, "a role left out is not derived from primary")
            assertTrue("--primary: #84c2ba;" in stylesheet)
            assertTrue("@media (prefers-color-scheme: dark)" in stylesheet)

            assertEquals(SVG, get(sympauthy, "/branding/logo").body())
            assertEquals(SVG, get(sympauthy, "/branding/logo-dark").body(), "the logo stands in for the dark one")
            assertEquals(
                """{"display_name":"Acme","dark_mode":"auto"}""",
                get(sympauthy, "/branding/brand.json").body(),
            )
        }
    }

    @ParameterizedTest(name = "leaves the dark roles out under dark-mode off on {0}")
    @EnumSource(Database::class)
    fun leavesTheDarkRolesOutUnderDarkModeOff(database: Database) {
        withBrandedContainer(database, uiConfig("theme" to mapOf("dark-mode" to "off"))) { sympauthy ->
            val stylesheet = get(sympauthy, "/branding/tokens.css").body()
            assertFalse("prefers-color-scheme" in stylesheet)
            assertFalse("""data-theme="dark"""" in stylesheet)
            assertTrue(""""dark_mode":"off"""" in get(sympauthy, "/branding/brand.json").body())
        }
    }

    @ParameterizedTest(name = "fetches an image once and answers it from memory on {0}")
    @EnumSource(Database::class)
    fun fetchesAnImageOnceAndAnswersItFromMemory(database: Database) {
        val requests = AtomicInteger()
        val query = AtomicReference<String>()
        withImageHost(status = { requests.incrementAndGet(); 200 }, onRequest = { query.set(it.rawQuery) }) { url ->
            withBrandedContainer(database, uiConfig("logo" to "$url?$SIGNED_QUERY")) { sympauthy ->
                val logo = awaitBody(sympauthy, "/branding/logo") { it == SVG }
                assertEquals(SVG, logo)
                repeat(3) { get(sympauthy, "/branding/logo") }
                assertEquals(1, requests.get(), "the host hears nothing as pages are read")
                assertEquals(SIGNED_QUERY, query.get(), "the URL is fetched as it was written")
            }
        }
    }

    private fun uiConfig(vararg ui: Pair<String, Any>): Map<String, Any> = mapOf("ui" to mapOf(*ui))

    private fun withBrandedContainer(
        database: Database,
        config: Map<String, Any>,
        block: (SympauthyContainer) -> Unit,
    ) = withCustomContainer(
        database,
        build = { fixture, registry ->
            container(fixture, config(registry) and ADMIN_TURNED_OFF and config, registry)
                .withCopyToContainer(Transferable.of(SVG), LOGO_PATH)
        },
        block = { sympauthy, _ -> block(sympauthy) },
    )

    /**
     * Runs [block] with the address of a host on this machine, reachable from the containers started in it, which
     * answers [SVG] under the status [status] gives, handing each request's address to [onRequest].
     */
    private fun withImageHost(status: () -> Int, onRequest: (URI) -> Unit = {}, block: (String) -> Unit) =
        withHost("/logo.svg", { exchange ->
            onRequest(exchange.requestURI)
            val body = SVG.toByteArray()
            exchange.sendResponseHeaders(status(), body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }, block)

    private fun get(
        sympauthy: SympauthyContainer,
        path: String,
        vararg headers: Pair<String, String>,
    ): HttpResponse<String> = httpGet("${sympauthy.baseUrl}$path", mapOf(*headers))

    /**
     * [path] asked for with [accept] as the only type accepted, which [get] cannot do: `httpGet` always adds its own.
     */
    private fun getAccepting(sympauthy: SympauthyContainer, path: String, accept: String): HttpResponse<String> =
        HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("${sympauthy.baseUrl}$path")).header("Accept", accept).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    /**
     * The body of [path] once [accepted] holds of it: an image is fetched after the server is up.
     */
    private fun awaitBody(sympauthy: SympauthyContainer, path: String, accepted: (String) -> Boolean): String {
        var body: String? = null
        await {
            body = get(sympauthy, path).body()
            accepted(body.orEmpty())
        }
        return body!!
    }

    private companion object {
        const val LOGO_PATH = "/branding/logo.svg"
        const val SIGNED_QUERY = "sig=abc+def/ghi="
        const val SVG = """<svg xmlns="http://www.w3.org/2000/svg"><title>Acme</title></svg>"""
    }
}
