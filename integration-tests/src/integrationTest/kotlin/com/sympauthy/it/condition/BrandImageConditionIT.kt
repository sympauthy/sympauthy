package com.sympauthy.it.condition

import com.sympauthy.it.Database
import com.sympauthy.it.SVG
import com.sympauthy.it.await
import com.sympauthy.it.httpGet
import com.sympauthy.it.withImageHost
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Condition scenario — **a host that is down degrades the condition of the brand image fetched from it without
 * taking the server down.**
 *
 * A host answering `503` leaves the logo answered as if it were not configured and lists it under `brand-images` on
 * `/health`, which still answers `200`. Once the host answers, the image is fetched again and reported up once its
 * quiet period has passed.
 *
 * Source: [#200](https://github.com/sympauthy/sympauthy/issues/200), and `docs/design/branding.md`.
 */
@Tag("condition")
class BrandImageConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "an image host being down degrades and recovers on {0}")
    @EnumSource(Database::class)
    fun imageHostBeingDownDegradesAndRecovers(database: Database) {
        val answering = AtomicBoolean(false)
        withImageHost(status = { if (answering.get()) 200 else 503 }) { url ->
            withBrandedContainer(database, "logo" to url) { sympauthy ->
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

    private fun logo(sympauthy: SympauthyContainer) = httpGet("${sympauthy.baseUrl}/branding/logo")
}
