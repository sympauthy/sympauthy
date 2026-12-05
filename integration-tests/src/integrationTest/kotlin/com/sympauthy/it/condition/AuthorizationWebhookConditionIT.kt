package com.sympauthy.it.condition

import com.sympauthy.it.Database
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Condition scenario — **a client's authorization webhook that keeps failing is no longer called, the authorizations
 * it would have answered get the client's `on-failure` policy at once, and `/health` lists the client's webhook as
 * degraded until it has answered again.**
 *
 * The scenario points the client at a webhook answering `500`, and signs a person up and in until its breaker opens:
 * each authorization completes under the policy, and `/health` lists the client under `authorization-webhooks`. The
 * next authorization completes without the webhook hearing of it. Once the webhook answers and the breaker has
 * refused calls for its whole open duration, the next authorization is its test call, and the webhook is reported up
 * once its quiet period has passed.
 *
 * Issue: [#827](https://github.com/sympauthy/sympauthy/issues/827), and `docs/design/logging.md`.
 */
@Tag("condition")
class AuthorizationWebhookConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "an authorization webhook that keeps failing is no longer called until it returns on {0}")
    @EnumSource(Database::class)
    fun authorizationWebhookKeepsFailing(database: Database) {
        val calls = AtomicInteger()
        val answering = AtomicBoolean(false)
        withWebhook(calls, answering) { url ->
            withCustomContainer(
                database,
                build = { fixture, registry ->
                    val webhook = mapOf(
                        "clients" to mapOf(
                            registry.clientId() to mapOf(
                                "webhooks" to mapOf("authorization" to mapOf("url" to url, "secret" to SECRET)),
                            ),
                        ),
                    )
                    container(
                        fixture,
                        config(registry) and ADMIN_TURNED_OFF and webhook and
                            circuitBreakerConfig("authorization-webhooks"),
                        registry,
                    )
                },
            ) { sympauthy, registry ->
                assertIndicator(health(sympauthy), "authorization-webhooks", "UP", "feature")

                signUp(registry)
                repeat(FAILURE_THRESHOLD - 1) { signIn(sympauthy, registry, DEFAULT_EMAIL) }
                assertEquals(FAILURE_THRESHOLD, calls.get(), "the webhook is called once per authorization")

                val degraded = health(sympauthy)
                assertEquals("DEGRADED", degraded.status, "/health reports a dependency degraded")
                assertIndicator(degraded, "authorization-webhooks", "DEGRADED", "feature")
                assertTrue(
                    registry.clientId() in degraded.indicator("authorization-webhooks").details,
                    "the degraded webhook is listed by its client: $degraded",
                )

                signIn(sympauthy, registry, DEFAULT_EMAIL)
                assertEquals(FAILURE_THRESHOLD, calls.get(), "an open breaker does not call the webhook")

                answering.set(true)
                Thread.sleep(OPEN_DURATION.toMillis())

                signIn(sympauthy, registry, DEFAULT_EMAIL)
                assertEquals(FAILURE_THRESHOLD + 1, calls.get(), "the breaker lets its test call through")
                awaitHealth(sympauthy) { it.indicator("authorization-webhooks").status == "UP" }
            }
        }
    }

    /**
     * Runs [block] with the address of a webhook on this machine, reachable from the containers started in it, which
     * counts each call in [calls] and answers it with a `500` until [answering] is set, and with no decision after.
     */
    private fun withWebhook(calls: AtomicInteger, answering: AtomicBoolean, block: (String) -> Unit) =
        withHost("/authorize", { exchange ->
            calls.incrementAndGet()
            val body = """{"scopes":{}}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (answering.get()) 200 else 500, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }, block)

    private companion object {
        const val SECRET = "webhook-secret"
    }
}
