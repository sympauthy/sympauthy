package com.sympauthy.it.condition

import com.sympauthy.it.Database
import com.sympauthy.it.await
import com.sympauthy.it.withHost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Condition scenario — **a receiver that keeps failing is no longer called, the authorizations it would have answered
 * get the client's `on-failure` policy at once, and `/health` lists the receiver as degraded until it has answered
 * again.**
 *
 * The scenario declares a receiver of the `authorization` callback answering `500`, references it from the client, and
 * signs a person up and in until its breaker opens: each authorization completes under the policy, and `/health`
 * lists the receiver by its id under `receivers`. The next authorization completes without the receiver hearing of it.
 * Once the receiver answers, authorizations go on completing without it until the breaker has refused calls for its
 * whole open duration; the first after that is its test call, and the receiver is reported up once its quiet period
 * has passed.
 *
 * Source: [#827](https://github.com/sympauthy/sympauthy/issues/827) and
 * [#842](https://github.com/sympauthy/sympauthy/issues/842), and `docs/design/logging.md`.
 */
@Tag("condition")
class ReceiverConditionIT : AbstractConditionIT() {

    @ParameterizedTest(name = "a receiver that keeps failing is no longer called until it returns on {0}")
    @EnumSource(Database::class)
    fun receiverThatKeepsFailingIsNoLongerCalledUntilItReturns(database: Database) {
        val calls = AtomicInteger()
        val answering = AtomicBoolean(false)
        withWebhook(calls, answering) { url ->
            withCustomContainer(
                database,
                build = { fixture, (registry) ->
                    val receiver = mapOf(
                        "receivers" to mapOf(
                            RECEIVER to mapOf("url" to url, "secret" to SECRET, "callbacks" to listOf("authorization")),
                        ),
                        "clients" to mapOf(registry.clientId() to mapOf("receivers" to listOf(RECEIVER))),
                    )
                    container(
                        fixture,
                        config(registry) and ADMIN_TURNED_OFF and receiver and circuitBreakerConfig("receivers"),
                        registry,
                    )
                },
            ) { sympauthy, (registry) ->
                assertIndicator(health(sympauthy), "receivers", "UP", "feature")

                signUp(registry)
                repeat(FAILURE_THRESHOLD - 1) { signIn(sympauthy, registry, DEFAULT_EMAIL) }
                assertEquals(FAILURE_THRESHOLD, calls.get(), "the receiver is called once per authorization")

                val degraded = health(sympauthy)
                assertEquals("DEGRADED", degraded.status, "/health reports a dependency degraded")
                assertIndicator(degraded, "receivers", "DEGRADED", "feature")
                assertTrue(
                    RECEIVER in degraded.indicator("receivers").details,
                    "the degraded receiver is listed by its id: $degraded",
                )

                signIn(sympauthy, registry, DEFAULT_EMAIL)
                assertEquals(FAILURE_THRESHOLD, calls.get(), "an open breaker does not call the receiver")

                answering.set(true)
                await {
                    signIn(sympauthy, registry, DEFAULT_EMAIL)
                    calls.get() > FAILURE_THRESHOLD
                }
                assertEquals(FAILURE_THRESHOLD + 1, calls.get(), "the breaker lets one test call through")
                awaitHealth(sympauthy) { it.indicator("receivers").status == "UP" }
            }
        }
    }

    /**
     * Runs [block] with the address of a receiver on this machine, reachable from the containers started in it, which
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
        const val RECEIVER = "backend"
        const val SECRET = "webhook-secret"
    }
}
