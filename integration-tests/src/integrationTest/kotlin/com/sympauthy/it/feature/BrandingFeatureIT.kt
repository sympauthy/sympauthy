package com.sympauthy.it.feature

import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertEquals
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
 * With nothing configured the paths answer SympAuthy's own tokens and marks, and refuse a path or a method they do
 * not answer as the router does. A configured file is answered as it is, and a configured URL is fetched once and
 * answered from memory, so the host hears nothing as pages are read.
 *
 * No unit test reaches this. Whether the tokens and marks are in the native image, and whether a request reaches
 * the routes, are what the running server says, and a fetch leaves the container for a host on the machine running
 * the test.
 *
 * Issue: [#200](https://github.com/sympauthy/sympauthy/issues/200), and `docs/design/branding.md`.
 */
@Tag("feature")
class BrandingFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "answers the default brand with nothing configured on {0}")
    @EnumSource(Database::class)
    fun answersSympAuthysBrandWithNothingConfigured(database: Database) {
        withBrandedContainer(database, emptyMap()) { sympauthy ->
            val stylesheet = get(sympauthy, "/branding/tokens.css").body()
            assertTrue("--primary:" in stylesheet, "the design system's tokens are in the native image")
            listOf("icon", "logo", "logo-dark").forEach { image ->
                val answer = get(sympauthy, "/branding/$image")
                assertEquals(200, answer.statusCode(), "$image answers")
                assertTrue(answer.body().isNotEmpty(), "$image is SympAuthy's mark, in the native image")
            }

            assertEquals(404, get(sympauthy, "/branding/nothing-here").statusCode())
            assertEquals(405, httpPost("${sympauthy.baseUrl}/branding/logo", "text/plain", "").statusCode())
            assertEquals(200, getAccepting(sympauthy, "/branding/logo", "image/*").statusCode())
            assertEquals(200, getAccepting(sympauthy, "/branding/tokens.css", "text/*").statusCode())
        }
    }

    @ParameterizedTest(name = "answers the configured file on {0}")
    @EnumSource(Database::class)
    fun answersTheConfiguredFile(database: Database) {
        withBrandedContainer(database, uiConfig("logo" to LOGO_PATH)) { sympauthy ->
            assertEquals(SVG, get(sympauthy, "/branding/logo").body())
            assertEquals(SVG, get(sympauthy, "/branding/logo-dark").body(), "the logo stands in for the dark one")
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
