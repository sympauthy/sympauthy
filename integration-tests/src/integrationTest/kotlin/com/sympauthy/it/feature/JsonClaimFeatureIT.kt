package com.sympauthy.it.feature

import com.nimbusds.jwt.SignedJWT
import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.api.ClientApi
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.api.UserApi
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.requireIdToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **a deployment keeps a document about a person in a claim of type `json`, and every
 * place that answers the claim answers it as the object it is.**
 *
 * `preferences` is a `json` claim held to a `max-size` of 64 bytes and published in every place that
 * carries a value: the id token, `/userinfo`, the access token and the introspection response. It is the
 * person's, restricted to the audience of the confidential client, so both the person's own token and the
 * client may write it. A person signs up, and the client writes a document for them through
 * `PATCH /api/v1/client/users/{userId}/claims`, which the person reads through `GET /api/v1/user/claims`. The
 * person replaces it through the `PATCH` beside that read, and the client reads the replacement back, as does an
 * administrator through `GET /api/v1/admin/users/{userId}/claims`. The person signs in again, and the id
 * token, the access token, the `/userinfo` read with that access token and its introspection by the client
 * each carry the replacement as a nested object.
 *
 * No unit test reaches this: what is proved is that a document survives each request body, the column,
 * each response body and each JWT on a real server and database, every one of which serializes it its own
 * way.
 *
 * Source: [sympauthy#483](https://github.com/sympauthy/sympauthy/issues/483), and `docs/design/claims.md`.
 */
@Tag("feature")
class JsonClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a document is answered as an object by every place publishing it on {0}")
    @EnumSource(Database::class)
    fun documentIsAnsweredAsAnObjectByEveryPlacePublishingIt(database: Database) {
        withAdminAndApp(
            database, "openid", "admin:users:read",
            appConfig = jsonClaimConfig(),
        ) { sympauthy, admin, app ->
            val adminToken = signUpFirstAdmin(sympauthy, admin)
            val signedUp = signUpAndExchange(sympauthy, app, EMAIL)
            val userId = UUID.fromString(subjectOf(sympauthy, signedUp.idToken))
            val callerToken = clientCredentialsToken(sympauthy, app, "users:claims:write", "users:claims:read")

            val stored = withApiClient(sympauthy, token = callerToken) { ctx ->
                ctx.getBean(ClientApi::class.java)
                    .updateUserClaims(userId, mutableMapOf("preferences" to DOCUMENT))
                    .block()
            }
            assertEquals(DOCUMENT, stored?.claims?.get("preferences"), "the client write answers the document")

            val readByPerson = withApiClient(sympauthy, token = signedUp.accessToken) { ctx ->
                ctx.getBean(UserApi::class.java).getClaims().block()
            }
            assertEquals(
                DOCUMENT,
                readByPerson?.claims?.get("preferences"),
                "the person reads the document the client wrote",
            )

            val rewritten = withApiClient(sympauthy, token = signedUp.accessToken) { ctx ->
                ctx.getBean(UserApi::class.java).updateClaims(mutableMapOf("preferences" to REWRITTEN)).block()
            }
            assertEquals(REWRITTEN, rewritten?.claims?.get("preferences"), "the person write answers the document")

            val readByClient = withApiClient(sympauthy, token = callerToken) { ctx ->
                ctx.getBean(ClientApi::class.java).getUserClaims(userId).block()
            }
            assertEquals(REWRITTEN, readByClient?.claims?.get("preferences"), "the client reads the person write")

            val readByAdmin = withApiClient(sympauthy, token = adminToken) { ctx ->
                ctx.getBean(AdminApi::class.java).listUserClaims(userId, size = 100).block()
            }
            assertEquals(
                REWRITTEN,
                readByAdmin?.claims?.singleOrNull { it.claimId == "preferences" }?.value,
                "an administrator reads the document",
            )

            val signedIn = signInAndExchange(sympauthy, app, EMAIL)
            assertEquals(
                REWRITTEN,
                verifyIdTokenSignature(sympauthy, requireIdToken(signedIn.idToken)).getJSONObjectClaim("preferences"),
                "the id token carries the document as an object",
            )
            assertEquals(
                REWRITTEN,
                SignedJWT.parse(signedIn.accessToken).jwtClaimsSet.getJSONObjectClaim("preferences"),
                "the access token carries the document as an object",
            )

            val userInfo = withApiClient(sympauthy, token = signedIn.accessToken) { ctx ->
                ctx.getBean(OpenidApi::class.java).getUserInfo().block()
            }
            assertEquals(REWRITTEN, userInfo?.get("preferences"), "/userinfo carries the document as an object")

            assertEquals(
                REWRITTEN,
                introspectedMembers(sympauthy, app, signedIn.accessToken)["preferences"],
                "the introspection response carries the document as an object",
            )
        }
    }

    /**
     * The `json` claim, and the scopes of the client API the confidential client is allowed beside `openid`.
     *
     * The claim is the person's, so its person doors may open, and restricted to `default` — the audience
     * the client takes from `templates.clients.default` — so its client write door may open too. Every
     * door but the client write is the literal `"true"`, which is what lets the person's own grant carry
     * the claim in each place without a scope for it, while the client write takes `users:claims:write`.
     * `features.grant-unhandled-scopes` is what hands that scope out, there being no granting rule for it.
     */
    private fun jsonClaimConfig(): Map<String, Any> = mapOf(
        "claims" to mapOf(
            "preferences" to mapOf(
                "enabled" to true,
                "type" to "json",
                "template" to "personal",
                "audience" to "default",
                "max-size" to 64,
                "published-in" to listOf("id-token", "userinfo", "access-token", "introspection"),
                "acl" to mapOf(
                    "readable-by-person" to "true",
                    "writable-by-person" to "true",
                    "readable-by-client" to "true",
                    "writable-by-client" to """SCOPE_IS_GRANTED("users:claims:write")""",
                ),
            ),
        ),
        "features" to mapOf("grant-unhandled-scopes" to true),
        "clients" to mapOf(
            APP_CLIENT_ID to mapOf("allowed-scopes" to listOf("openid", "users:claims:read", "users:claims:write")),
        ),
    )

    private companion object {
        const val EMAIL = "json-claim@example.com"

        /** 39 bytes once serialized, under the 64 the claim is held to. */
        val DOCUMENT = mapOf("theme" to "dark", "panels" to listOf("grants", "users"))

        /** Nested a level deeper than [DOCUMENT], and still under the 64 bytes. */
        val REWRITTEN = mapOf("theme" to "light", "layout" to mapOf("density" to "compact"))
    }
}
