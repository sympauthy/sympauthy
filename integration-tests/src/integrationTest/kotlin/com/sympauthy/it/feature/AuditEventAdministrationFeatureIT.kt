package com.sympauthy.it.feature

import com.nimbusds.jwt.SignedJWT
import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.AdminAuditEventResource
import com.sympauthy.api.client.model.AdminCollectionCapabilitiesResource
import com.sympauthy.api.client.model.AdminRevokeGrantsInputResource
import com.sympauthy.api.client.model.SignInInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **an administrator lists the security events the record holds, filtered, searched and ordered
 * in the database, with the persons and the clients each names.**
 *
 * A person signs up through the confidential client `backend`, has a sign-in refused for a wrong password, and
 * signs in again; `backend` presents a wrong secret at the token endpoint; the administrator revokes the second
 * sign-in's grant. Listing the person's refused sign-ins answers one, with its reason, the person embedded by their
 * address, no actor and the address it came from. Listing `backend`'s events finds its failed authentication as
 * about the client, by its display name. The Logoff names the administrator who revoked the grant. A time range
 * keeps only what was written within it, the collection reads oldest first unless asked otherwise, and `q` finds an
 * event by its address and by its id; a criterion on the address is refused. The capability document publishes
 * the fields, the searched fields, the default order, and the time with the configured retention.
 *
 * Source: [sympauthy#879](https://github.com/sympauthy/sympauthy/issues/879).
 */
@Tag("feature")
class AuditEventAdministrationFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "an administrator lists the security events the record holds on {0}")
    @EnumSource(Database::class)
    fun listsTheSecurityEvents(database: Database) {
        withAdminAndBackend(database) { sympauthy, admin, backend ->
            val adminToken = signUpFirstAdmin(sympauthy, admin, ADMIN_EMAIL)
            val adminId = UUID.fromString(SignedJWT.parse(adminToken).jwtClaimsSet.subject)
            val personId = UUID.fromString(subjectOf(sympauthy, signUpAndExchange(sympauthy, backend).idToken))
            refuseSignIn(sympauthy, backend, DEFAULT_EMAIL, "not-the-password")
            val signedIn = exchange(
                sympauthy, backend,
                backend.newFlow().withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }.run(),
            )
            val wrongSecret = httpPostForm(
                discovery(sympauthy).tokenEndpoint,
                mapOf(
                    "grant_type" to "client_credentials",
                    "client_id" to BACKEND_CLIENT_ID,
                    "client_secret" to "not-the-secret",
                ),
            )
            assertOAuthError(wrongSecret, 401, "invalid_client", "a wrong secret is refused")
            val sid = verifyIdTokenSignature(sympauthy, requireIdToken(signedIn.idToken)).getStringClaim("sid")
            revokeGrant(sympauthy, adminToken, UUID.fromString(sid))

            val refused = listEvents(
                sympauthy, adminToken,
                filter = mapOf(
                    "type" to "authentication.logon", "status" to "failure", "user" to personId.toString(),
                ),
            ).single()
            assertEquals("INVALID_CREDENTIALS", refused.reason, "the refusal says why")
            assertEquals(personId.toString(), refused.about.id, "the refusal is about the person")
            assertEquals(DEFAULT_EMAIL, refused.about.user?.claims?.get("email"), "named by their address")
            assertNull(refused.actor, "whoever sent a refused request has proven to be nobody")
            val address = checkNotNull(refused.address) { "the refusal says where it came from: $refused" }

            val failedClient = listEvents(
                sympauthy, adminToken, filter = mapOf("client" to BACKEND_CLIENT_ID, "status" to "failure"),
            ).single { it.about.kind.value == "client" }
            assertEquals(BACKEND_CLIENT_ID, failedClient.about.id, "the failure is about the client")
            assertEquals(BACKEND_DISPLAY_NAME, failedClient.about.displayName, "named by its display name")

            val logoff = listEvents(
                sympauthy, adminToken,
                filter = mapOf("type" to "authentication.logoff", "user" to personId.toString()),
            ).single()
            assertEquals(adminId, logoff.actor?.user?.userId, "the administrator revoked the grant")
            assertNull(logoff.actor?.client, "the administrator alone revoked it")

            val all = listEvents(sympauthy, adminToken, filter = mapOf("user" to personId.toString()))
            assertEquals(all.sortedBy { it.time }.map { it.id }, all.map { it.id }, "oldest first by default")
            val newestFirst = listEvents(
                sympauthy, adminToken, filter = mapOf("user" to personId.toString()), sort = "-time",
            )
            assertEquals(all.map { it.time }.reversed(), newestFirst.map { it.time }, "newest first where asked")
            val (from, to) = all[1].time to all[all.size - 2].time
            val ranged = listEvents(
                sympauthy, adminToken,
                filter = mapOf(
                    "user" to personId.toString(), "time.gte" to from.toString(), "time.lte" to to.toString(),
                ),
            )
            assertEquals(
                all.filter { it.time in from..to }.map { it.id }.toSet(),
                ranged.map { it.id }.toSet(),
                "only what was written within the range",
            )

            assertTrue(
                listEvents(sympauthy, adminToken, q = address).any { it.id == refused.id },
                "the refusal is found by its address",
            )
            assertEquals(
                listOf(refused.id),
                listEvents(sympauthy, adminToken, q = refused.id.toString()).map { it.id },
                "the refusal is found by its id",
            )

            withApiClient(sympauthy, token = adminToken) { ctx ->
                val refusal = assertThrows<HttpClientResponseException>("the address is not a filter") {
                    ctx.getBean(AdminApi::class.java)
                        .listAuditEvents(filter = mutableMapOf("address" to address))
                        .block()
                }
                assertError(refusal, 400, "collection.filter.unknown_field", "the address is not a filter")
            }

            val capabilities = capabilities(sympauthy, adminToken)
            assertEquals(
                listOf("time", "type", "status", "user", "client"),
                capabilities.filters.map { it.field },
            )
            val types = capabilities.filters.single { it.field == "type" }.propertyValues.orEmpty()
            assertTrue(types.any { it.value == "authentication.logon" }, "the types are enumerated: $types")
            types.forEach { assertTrue(it.name.isNotBlank(), "each type is named: $it") }
            assertTrue(
                capabilities.search?.fields.orEmpty().containsAll(listOf("email", "client", "address", "id")),
                "the searched fields: ${capabilities.search}",
            )
            assertEquals("time", capabilities.defaultSort)
            assertEquals("time", capabilities.time?.field)
            assertEquals("P30D", capabilities.time?.retention, "the retention the deployment configured")
        }
    }

    /**
     * Posts a sign-in of [login] with [password] on a flow of its own through [registry]'s client, and asserts it is
     * refused.
     */
    private fun refuseSignIn(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        login: String,
        password: String,
    ) {
        val state = withFlowClient(sympauthy) { internalState(it.get(authorizeUrl(sympauthy, registry))) }
        withApiClient(sympauthy, state = state) { ctx ->
            assertThrows<HttpClientResponseException>("the sign-in of $login should be refused") {
                ctx.getBean(FlowApi::class.java).signIn(SignInInputResource(login = login, password = password)).block()
            }
        }
    }

    /**
     * Starts a container holding the admin client of `admin` and the confidential client `backend`, named and allowed
     * to ask for a `client_credentials` token, keeping events for thirty days, and runs [block] against it.
     */
    private fun withAdminAndBackend(
        database: Database,
        block: (SympauthyContainer, InteractiveFlowRegistry, InteractiveFlowRegistry) -> Unit,
    ) {
        database.createFixture().use { fixture ->
            InteractiveFlowRegistry.forClient(Client.publicClient(ADMIN_CLIENT_ID)).use { admin ->
                InteractiveFlowRegistry.forClient(Client.confidentialClient(BACKEND_CLIENT_ID, BACKEND_CLIENT_SECRET))
                    .withFlowId(BACKEND_FLOW_ID)
                    .use { backend ->
                        val backendConfig = mapOf(
                            "audit" to mapOf("retention" to "30d"),
                            "clients" to mapOf(
                                BACKEND_CLIENT_ID to mapOf(
                                    "display-name" to BACKEND_DISPLAY_NAME,
                                    "allowed-grant-types" to listOf("authorization_code", "client_credentials"),
                                ),
                            ),
                        )
                        container(fixture, config(backend) and backendConfig, admin, backend)
                            .withAdmin()
                            .withAdminClient(admin, "openid", "admin:audit:read", "admin:grants:write")
                            .use { sympauthy -> withStartedContainer(sympauthy) { block(it, admin, backend) } }
                    }
            }
        }
    }

    private fun listEvents(
        sympauthy: SympauthyContainer,
        token: String,
        filter: Map<String, String> = emptyMap(),
        q: String? = null,
        sort: String? = null,
    ): List<AdminAuditEventResource> = withApiClient(sympauthy, token = token) { ctx ->
        ctx.getBean(AdminApi::class.java)
            .listAuditEvents(filter = filter.toMutableMap(), q = q, sort = sort, size = 100)
            .block()
    }?.events ?: fail("the security events should be listed")

    private fun capabilities(sympauthy: SympauthyContainer, token: String): AdminCollectionCapabilitiesResource =
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).getAuditEventCapabilities().block()
        } ?: fail("the security event collection should publish what it accepts")

    private fun revokeGrant(sympauthy: SympauthyContainer, token: String, grantId: UUID) {
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java)
                .revokeGrants(AdminRevokeGrantsInputResource(grantIds = listOf(grantId)))
                .block()
        }
    }

    private companion object {
        const val ADMIN_CLIENT_ID = "admin-console"
        const val ADMIN_EMAIL = "admin@example.com"
        const val BACKEND_CLIENT_ID = "backend"
        const val BACKEND_CLIENT_SECRET = "audit-event-administration-secret-value"
        const val BACKEND_DISPLAY_NAME = "Backend"
        const val BACKEND_FLOW_ID = "backend-flow"
    }
}
