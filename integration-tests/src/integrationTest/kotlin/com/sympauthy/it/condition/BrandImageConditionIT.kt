package com.sympauthy.it.condition

import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Condition scenario — **a host that is down degrades the condition of the brand image fetched from it without
 * taking the server down, and an answer that is no image is not an outage at all.**
 *
 * A host answering `503` leaves the logo answered as if it were not configured and lists it under `brand-images` on
 * `/health`, which still answers `200`. Once the host answers, the image is fetched again and reported up once its
 * quiet period has passed. A host answering `404` is asked once, and degrades nothing.
 *
 * Issue: [#200](https://github.com/sympauthy/sympauthy/issues/200), and `docs/design/branding.md`.
 */
@Tag("condition")
class BrandImageConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "an image host being down degrades and recovers on {0}")
    @EnumSource(Database::class)
    fun anImageHostBeingDownDegradesAndRecovers(database: Database) {
        val answering = AtomicBoolean(false)
        withImageHost(status = { if (answering.get()) 200 else 503 }) { url ->
            withBrandedContainer(database, url) { sympauthy ->
                assertNotEquals(SVG, logo(sympauthy).body(), "the logo answers as if not configured")
                val degraded = awaitHealth(sympauthy) { it.indicator("brand-images").status == "DEGRADED" }
                assertIndicator(degraded, "brand-images", "DEGRADED", "feature")
                assertTrue("logo" in degraded.indicator("brand-images").details, degraded.toString())

                answering.set(true)

                await { logo(sympauthy).body() == SVG }
                awaitHealth(sympauthy) { it.indicator("brand-images").status == "UP" }
            }
        }
    }

    @ParameterizedTest(name = "an answer that is no image is no outage on {0}")
    @EnumSource(Database::class)
    fun anAnswerThatIsNoImageIsNoOutage(database: Database) {
        val requests = AtomicInteger()
        withImageHost(status = { requests.incrementAndGet(); 404 }) { url ->
            withBrandedContainer(database, url) { sympauthy ->
                await { "Image 'logo'" in sympauthy.logs }
                val logo = logo(sympauthy)
                assertEquals(200, logo.statusCode())
                assertNotEquals(SVG, logo.body(), "the logo answers as if it were not configured")
                assertIndicator(health(sympauthy), "brand-images", "UP", "feature")
                assertEquals(1, requests.get(), "an answer is not tried again")
            }
        }
    }

    private fun withBrandedContainer(database: Database, logo: String, block: (SympauthyContainer) -> Unit) =
        withCustomContainer(
            database,
            build = { fixture, registry ->
                val ui = mapOf("ui" to mapOf("logo" to logo))
                container(fixture, config(registry) and ADMIN_TURNED_OFF and ui, registry)
            },
            block = { sympauthy, _ -> block(sympauthy) },
        )

    /**
     * Runs [block] with the address of an image on a host on this machine, which answers [SVG] under the status
     * [status] gives.
     */
    private fun withImageHost(status: () -> Int, block: (String) -> Unit) =
        withHost("/logo.svg", { exchange ->
            val body = SVG.toByteArray()
            exchange.sendResponseHeaders(status(), body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }, block)

    private fun logo(sympauthy: SympauthyContainer) = httpGet("${sympauthy.baseUrl}/branding/logo")

    private companion object {
        const val SVG = """<svg xmlns="http://www.w3.org/2000/svg"><title>Acme</title></svg>"""
    }
}
