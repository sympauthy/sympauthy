package com.sympauthy.it.condition

import com.nimbusds.jose.util.JSONObjectUtils
import com.sympauthy.it.Database
import com.sympauthy.it.DatabaseFixture
import com.sympauthy.it.await
import com.sympauthy.it.generatePkce
import com.sympauthy.it.httpGet
import com.sympauthy.it.httpPostForm
import com.sympauthy.it.location
import com.sympauthy.it.queryParam
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.net.http.HttpResponse

/**
 * Condition scenario — **a database that keeps failing is no longer called, the requests needing it are answered at
 * once while it is not, and `/health` says the database cuts requests until it has answered again.**
 *
 * The scenario stops PostgreSQL under a running server. The token endpoint, asked to redeem a code it would look up,
 * fails until the database's breaker opens and is answered `503` `temporarily_unavailable` with `Retry-After` from
 * then on. An authorization request is redirected to the client with the same error and its `state`, and `/health`
 * reports the database `UNAVAILABLE` while readiness stays up. Once PostgreSQL is started again, the breaker's test
 * call lets the code through to be refused as unknown, and the database is reported degraded, then up once its
 * quiet period has passed.
 *
 * It runs on PostgreSQL alone: H2 runs inside the server's own process, where nothing can stop it under the server.
 *
 * Source: [#827](https://github.com/sympauthy/sympauthy/issues/827), and `docs/design/logging.md`.
 */
@Tag("condition")
class DatabaseConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "a database that keeps failing cuts the requests needing it until it returns on {0}")
    @EnumSource(Database::class, names = ["POSTGRES"])
    fun databaseThatKeepsFailingCutsTheRequestsNeedingItUntilItReturns(database: Database) {
        val postgres = DatabaseFixture.OwnPostgres()
        withCustomContainer(
            database,
            fixture = postgres,
            build = { fixture, (registry) ->
                container(
                    fixture,
                    config(registry) and ADMIN_TURNED_OFF and circuitBreakerConfig("database"),
                    registry,
                )
            },
        ) { sympauthy, (registry) ->
            assertIndicator(health(sympauthy), "database", "UP", "requests")

            postgres.stop()

            var cut: HttpResponse<String>? = null
            await {
                cut = redeemUnknownCode(sympauthy, registry)
                cut!!.statusCode() == 503
            }
            assertEquals(
                "temporarily_unavailable", JSONObjectUtils.parse(cut!!.body())["error"],
                "a request cut by the breaker is answered temporarily_unavailable",
            )
            assertTrue(cut!!.headers().firstValue("Retry-After").isPresent, "a cut request says when to retry")

            val authorize = httpGet(authorizeUrl(sympauthy, registry))
            assertEquals(303, authorize.statusCode(), "an authorization request is answered by a redirect")
            val location = checkNotNull(authorize.location) { "authorize 303 had no Location" }
            assertTrue(location.startsWith(registry.redirectUri()), "the redirect goes to the client: $location")
            assertEquals("temporarily_unavailable", queryParam(location, "error"))
            assertEquals(CLIENT_STATE, queryParam(location, "state"))

            val unavailable = health(sympauthy)
            assertEquals("UNAVAILABLE", unavailable.status, "/health reports the database cutting requests")
            assertIndicator(unavailable, "database", "UNAVAILABLE", "requests")
            assertEquals(
                200, httpGet("${sympauthy.baseUrl}/health/readiness").statusCode(),
                "readiness stays up while the database cuts requests",
            )

            postgres.restart()

            await { redeemUnknownCode(sympauthy, registry).statusCode() == 400 }
            assertIndicator(health(sympauthy), "database", "DEGRADED", "requests")
            awaitHealth(sympauthy) { it.indicator("database").status == "UP" }
        }
    }

    /**
     * Asks the token endpoint to redeem a code it never issued, which it has to look up: refused as `400` while the
     * database answers.
     */
    private fun redeemUnknownCode(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry) =
        httpPostForm(
            discovery(sympauthy).tokenEndpoint,
            mapOf(
                "grant_type" to "authorization_code",
                "code" to "never-issued",
                "redirect_uri" to registry.redirectUri(),
                "client_id" to registry.clientId(),
                "code_verifier" to generatePkce().verifier,
            ),
        )
}
