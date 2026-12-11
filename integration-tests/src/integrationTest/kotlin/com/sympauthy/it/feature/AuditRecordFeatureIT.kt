package com.sympauthy.it.feature

import com.nimbusds.jwt.SignedJWT
import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.AdminRevokeGrantsInputResource
import com.sympauthy.api.client.model.SignInInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.AuditLogRecord
import com.sympauthy.it.AuditLogRecord.Companion.ASSIGN_PRIVILEGES
import com.sympauthy.it.AuditLogRecord.Companion.CREATE_USER
import com.sympauthy.it.AuditLogRecord.Companion.ENABLE_MFA_FACTORS
import com.sympauthy.it.AuditLogRecord.Companion.INFO
import com.sympauthy.it.AuditLogRecord.Companion.LOGOFF
import com.sympauthy.it.AuditLogRecord.Companion.LOGON
import com.sympauthy.it.AuditLogRecord.Companion.REMOVE_PRIVILEGES
import com.sympauthy.it.AuditLogRecord.Companion.UPDATE_USER
import com.sympauthy.it.AuditLogRecord.Companion.WARN
import com.sympauthy.it.Database
import com.sympauthy.it.MockCollector
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import com.sympauthy.testcontainers.flow.Totp
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **every security event the server records reaches its collector as a log record of the scope
 * `com.sympauthy.audit` carrying the OCSF event, and what is not a security event reaches it as nothing.**
 *
 * Each scenario exports to a mock collector that keeps the records of that scope. A sign-up enrolling a second
 * factor is a Create, an Update naming the address, an Enable MFA Factors and a Logon, all of one change; a sign-in
 * with the password and a TOTP is one Logon with `is_mfa`, the product and OCSF version, the account, the grant it
 * opened as its `session` — the `sid` of the id token — where the request came from, and the request's trace. Every
 * record is named after its OCSF class and activity and carries its event's `metadata.uid`.
 *
 * A wrong password for an account is a failed Logon naming it, with no actor, at `WARN`; a sign-in for an identifier
 * no account has records nothing. A revocation through the revocation endpoint and a logout are each a Logoff naming
 * the person and the client, and an administrator revoking two grants is a Logoff for each, naming the administrator
 * and sharing one correlation id. A consent is an Assign Privileges the first time and nothing the second, and its
 * revocation by an administrator a Remove Privileges naming them. A client sending a wrong secret is a failed Logon
 * naming the client as a service, and one naming no configured client records nothing; nor do a code exchange, a
 * refresh, an introspection, a `/userinfo` call or a `client_credentials` token.
 *
 * Issues: [#310](https://github.com/sympauthy/sympauthy/issues/310), and `docs/design/audit.md`.
 */
@Tag("feature")
class AuditRecordFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a sign-up and a sign-in are each recorded as they complete on {0}")
    @EnumSource(Database::class)
    fun signUpAndSignInAreRecorded(database: Database) {
        MockCollector().use { collector ->
            withContainer(database, collector.config() and ADMIN_TURNED_OFF and REQUIRED_TOTP) { sympauthy, registry ->
                var secret = ""
                val signedUp = registry.newFlow()
                    .withSignUpHandler { credentials() }
                    .withTotpEnrollmentHandler { data -> Totp.code(data.secret().also { secret = it }) }
                    .run()
                val userId = subjectOf(sympauthy, exchange(sympauthy, registry, signedUp).idToken)

                val signUp = awaitRecords(collector, listOf(CREATE_USER, UPDATE_USER, ENABLE_MFA_FACTORS, LOGON))
                assertEquals(1, signUp.map { it["metadata.correlation_uid"] }.distinct().size, "one change: $signUp")
                signUp.forEach { assertEquals(userId, it["user.uid"], "every event names the account: $it") }
                assertEquals(
                    listOf("email"),
                    signUp.single { it.eventName == UPDATE_USER }["unmapped.claims_changed"],
                    "the Update names the claim the person gave, and not its value",
                )

                val since = collector.records.size
                val signedIn = registry.newFlow()
                    .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
                    .withTotpChallengeHandler { Totp.code(secret) }
                    .run()
                val idToken = verifyIdTokenSignature(
                    sympauthy,
                    requireIdToken(exchange(sympauthy, registry, signedIn).idToken),
                )

                val logon = awaitRecords(collector, listOf(LOGON), since).single()
                assertEquals(INFO, logon.severityNumber, "a success is exported at INFO")
                assertEquals(1L, logon["status_id"], "the sign-in succeeded")
                assertEquals(true, logon["is_mfa"], "a second factor was proven")
                assertEquals("1.9.0", logon["metadata.version"])
                assertEquals("SympAuthy", logon["metadata.product.name"])
                assertEquals(userId, logon["user.uid"], "the Logon names the account")
                assertEquals(userId, logon["actor.user.uid"], "the person made the request")
                assertEquals(idToken.getStringClaim("sid"), logon["session.uid"], "the session is the grant opened")
                assertEquals(registry.clientId(), logon["service.uid"], "the Logon names the client")
                assertTrue((logon["src_endpoint.ip"] as? String).orEmpty().isNotBlank(), "the address: $logon")
                assertTrue(
                    (logon["http_request.user_agent"] as? String).orEmpty().isNotBlank(),
                    "the user agent: $logon",
                )
                assertTrue(TRACE_ID.matches(logon.traceId), "the Logon carries the request's trace: $logon")

                collector.records.forEach { record ->
                    assertEquals(
                        "ocsf.${(record["class_name"] as String).snakeCase()}.${
                            (record["activity_name"] as String).snakeCase()
                        }",
                        record.eventName,
                        "a record is named after its class and activity",
                    )
                }
                val ids = collector.records.map { it["metadata.uid"] as? String }
                assertTrue(ids.all { !it.isNullOrBlank() }, "every event carries its id: $ids")
            }
        }
    }

    @ParameterizedTest(name = "a refused sign-in is recorded only against an account on {0}")
    @EnumSource(Database::class)
    fun refusedSignInIsRecordedOnlyAgainstAnAccount(database: Database) {
        MockCollector().use { collector ->
            withContainer(database, collector.config() and ADMIN_TURNED_OFF) { sympauthy, registry ->
                val userId = subjectOf(sympauthy, signUpAndExchange(sympauthy, registry).idToken)
                awaitRecords(collector, listOf(CREATE_USER, UPDATE_USER, LOGON))
                val since = collector.records.size

                refuseSignIn(sympauthy, registry, DEFAULT_EMAIL, "not-the-password")
                refuseSignIn(sympauthy, registry, "nobody@example.com", DEFAULT_PASSWORD)
                signIn(sympauthy, registry, DEFAULT_EMAIL)

                val logons = awaitRecords(collector, listOf(LOGON, LOGON), since)
                val failed = logons.single { it["status_id"] == 2L }
                assertEquals(WARN, failed.severityNumber, "a failure is exported at WARN")
                assertEquals("INVALID_CREDENTIALS", failed["status_detail"])
                assertEquals(userId, failed["user.uid"], "the failed Logon names the account")
                assertEquals(DEFAULT_EMAIL, failed["user.name"], "the failed Logon names it as typed")
                assertNull(failed["actor"], "whoever sent a refused request has proven to be nobody")
            }
        }
    }

    @ParameterizedTest(name = "a revoked grant is recorded as a Logoff naming who revoked it on {0}")
    @EnumSource(Database::class)
    fun revokedGrantIsRecordedAsLogoff(database: Database) {
        MockCollector().use { collector ->
            withAdminAndApp(database, collector, REFRESHABLE_SCOPES) { sympauthy, admin, app ->
                val adminToken = signUpFirstAdmin(sympauthy, admin, ADMIN_EMAIL)
                val adminId = SignedJWT.parse(adminToken).jwtClaimsSet.subject
                val first = signUpAndExchange(sympauthy, app)
                val userId = subjectOf(sympauthy, first.idToken)
                val (revoked, loggedOut, last) = List(3) { signInAndExchange(sympauthy, app) }

                revoke(sympauthy, checkNotNull(revoked.refreshToken), app)
                val logout = httpGet(
                    checkNotNull(discovery(sympauthy).endSessionEndpoint) +
                        "?id_token_hint=" + encode(requireIdToken(loggedOut.idToken)) +
                        "&post_logout_redirect_uri=" + encode(SIGNED_OUT_URI),
                )
                assertEquals(303, logout.statusCode(), "the logout should succeed, body=${logout.body()}")
                val byAdmin = listOf(first, last).map { sidOf(sympauthy, it.idToken) }
                revokeGrants(sympauthy, adminToken, byAdmin.map(UUID::fromString))

                val logoffs = awaitRecords(collector, List(4) { LOGOFF }, about = { it.eventName == LOGOFF })
                    .associateBy { it["session.uid"] }
                logoffs.values.forEach { assertEquals(userId, it["user.uid"], "a Logoff names the person: $it") }
                listOf(revoked, loggedOut).map { sidOf(sympauthy, it.idToken) }.forEach { sid ->
                    val logoff = checkNotNull(logoffs[sid]) { "the grant $sid should have its Logoff: $logoffs" }
                    assertEquals(userId, logoff["actor.user.uid"], "the person signed out: $logoff")
                    assertEquals(app.clientId(), logoff["actor.application.uid"], "through the client: $logoff")
                }
                val adminLogoffs = byAdmin.map { sid -> checkNotNull(logoffs[sid]) { "no Logoff of $sid: $logoffs" } }
                adminLogoffs.forEach {
                    assertEquals(adminId, it["actor.user.uid"], "the administrator revoked it: $it")
                    assertNull(it["actor.application"], "the administrator alone revoked it: $it")
                }
                assertEquals(
                    1, adminLogoffs.map { it["metadata.correlation_uid"] }.distinct().size,
                    "one request revoking two grants is one change",
                )
            }
        }
    }

    @ParameterizedTest(name = "a consent is recorded where it widens and where it is revoked on {0}")
    @EnumSource(Database::class)
    fun consentIsRecordedWhereItWidensOrIsRevoked(database: Database) {
        MockCollector().use { collector ->
            withAdminAndApp(database, collector, CONSENTED_SCOPES) { sympauthy, admin, app ->
                val adminToken = signUpFirstAdmin(sympauthy, admin, ADMIN_EMAIL)
                val adminId = SignedJWT.parse(adminToken).jwtClaimsSet.subject
                val userId = subjectOf(sympauthy, signUpAndExchange(sympauthy, app).idToken)
                val person: (AuditLogRecord) -> Boolean = { it["user.uid"] == userId }

                val assigned = awaitRecords(
                    collector, listOf(CREATE_USER, UPDATE_USER, ASSIGN_PRIVILEGES, LOGON), about = person,
                ).single { it.eventName == ASSIGN_PRIVILEGES }
                assertTrue(
                    (assigned["privileges"] as List<*>).contains("email"),
                    "the Assign Privileges names the scopes consented: $assigned",
                )
                assertEquals(userId, assigned["actor.user.uid"], "the person consented: $assigned")

                val since = collector.records.size
                signInAndExchange(sympauthy, app)
                awaitRecords(collector, listOf(LOGON), since, person)

                val beforeRevocation = collector.records.size
                withApiClient(sympauthy, token = adminToken) { ctx ->
                    ctx.getBean(AdminApi::class.java).revokeConsent(UUID.fromString(userId), AUDIENCE).block()
                }
                val removed = awaitRecords(
                    collector, listOf(REMOVE_PRIVILEGES, LOGOFF, LOGOFF), beforeRevocation, person,
                ).single { it.eventName == REMOVE_PRIVILEGES }
                assertEquals(assigned["privileges"], removed["privileges"], "the scopes whose consent was revoked")
                assertEquals(adminId, removed["actor.user.uid"], "the administrator revoked it: $removed")
            }
        }
    }

    @ParameterizedTest(name = "a client failing to authenticate is recorded and a token request is not on {0}")
    @EnumSource(Database::class)
    fun clientFailingToAuthenticateIsRecorded(database: Database) {
        MockCollector().use { collector ->
            val client = Client.confidentialClient(clientId, CLIENT_SECRET)
            val exported = collector.config() and ADMIN_TURNED_OFF and tokensIssued
            withContainer(database, exported, client, REFRESHABLE_SCOPES) { sympauthy, registry ->
                val tokens = signUpAndExchange(sympauthy, registry)
                awaitRecords(collector, listOf(CREATE_USER, UPDATE_USER, LOGON))
                val since = collector.records.size

                val signedIn = signInAndExchange(sympauthy, registry)
                refresh(sympauthy, registry, checkNotNull(tokens.refreshToken))
                introspect(sympauthy, signedIn.accessToken, registry)
                withApiClient(sympauthy, token = signedIn.accessToken) { ctx ->
                    ctx.getBean(OpenidApi::class.java).getUserInfo().block()
                }
                clientCredentialsToken(sympauthy, registry)
                val tokenEndpoint = discovery(sympauthy).tokenEndpoint
                val unknown = httpPostForm(tokenEndpoint, clientCredentials("nobody", CLIENT_SECRET))
                assertOAuthError(unknown, 401, "invalid_client", "a client nobody configured is refused")
                val wrongSecret = httpPostForm(tokenEndpoint, clientCredentials(clientId, "not-the-secret"))
                assertOAuthError(wrongSecret, 401, "invalid_client", "a wrong secret is refused")

                val logons = awaitRecords(collector, listOf(LOGON, LOGON), since)
                val failed = logons.single { it["status_id"] == 2L }
                assertEquals(WARN, failed.severityNumber, "a failure is exported at WARN")
                assertEquals("INVALID_CREDENTIALS", failed["status_detail"])
                assertEquals(clientId, failed["user.uid"], "the failed Logon names the client")
                assertEquals(SERVICE, failed["user.type_id"], "a client is a service")
                assertNull(failed["actor"], "whoever sent a refused request has proven to be nobody")
            }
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

    /** Signs the person in with the default password through [registry]'s flow, and exchanges the code. */
    private fun signInAndExchange(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry) = exchange(
        sympauthy, registry,
        registry.newFlow().withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }.run(),
    )

    /** The `sid` of [idToken], the grant it was issued under. */
    private fun sidOf(sympauthy: SympauthyContainer, idToken: String?): String =
        verifyIdTokenSignature(sympauthy, requireIdToken(idToken)).getStringClaim("sid")

    private fun revokeGrants(sympauthy: SympauthyContainer, token: String, grantIds: List<UUID>) {
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).revokeGrants(AdminRevokeGrantsInputResource(grantIds = grantIds)).block()
        }
    }

    private fun clientCredentials(clientId: String, secret: String) = mapOf(
        "grant_type" to "client_credentials",
        "client_id" to clientId,
        "client_secret" to secret,
    )

    /**
     * Starts a container exporting to [collector], holding the admin client of `admin` and the confidential client of
     * `app`, whose grants refresh and whose authorization asks for [scopes], and runs [block] against it.
     */
    private fun withAdminAndApp(
        database: Database,
        collector: MockCollector,
        scopes: List<String>,
        block: (SympauthyContainer, InteractiveFlowRegistry, InteractiveFlowRegistry) -> Unit,
    ) {
        database.createFixture().use { fixture ->
            InteractiveFlowRegistry.forClient(Client.publicClient(ADMIN_CLIENT_ID)).use { admin ->
                InteractiveFlowRegistry.forClient(Client.confidentialClient(APP_CLIENT_ID, CLIENT_SECRET))
                    .withFlowId(APP_FLOW_ID)
                    .withScopes(*scopes.toTypedArray())
                    .use { app ->
                        val appConfig = mapOf(
                            "auth" to mapOf("token" to mapOf("refresh-enabled" to true)),
                            "clients" to mapOf(
                                APP_CLIENT_ID to mapOf(
                                    "allowed-scopes" to (REFRESHABLE_SCOPES + scopes).distinct(),
                                    "allowed-post-logout-redirect-uris" to listOf(SIGNED_OUT_URI),
                                ),
                            ),
                        )
                        container(fixture, config(app) and appConfig and collector.config(), admin, app)
                            .withAdmin()
                            .withAdminClient(admin, "openid", "admin:grants:write", "admin:consent:write")
                            .use { sympauthy -> withStartedContainer(sympauthy) { block(it, admin, app) } }
                    }
            }
        }
    }

    private fun String.snakeCase(): String = lowercase().replace(' ', '_')

    private val tokensIssued = mapOf(
        "auth" to mapOf("token" to mapOf("refresh-enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf(
                "allowed-grant-types" to listOf("authorization_code", "refresh_token", "client_credentials"),
            ),
        ),
    )

    private companion object {
        const val ADMIN_CLIENT_ID = "admin-console"
        const val ADMIN_EMAIL = "admin@example.com"
        const val APP_CLIENT_ID = "app"
        const val APP_FLOW_ID = "app-flow"
        const val CLIENT_SECRET = "audit-record-secret-value"
        const val SIGNED_OUT_URI = "https://app.example.com/signed-out"

        /** The audience every client but the administration's belongs to where none is named. */
        const val AUDIENCE = "default"

        /** The OCSF `type_id` of a user that is a service. */
        const val SERVICE = 4L

        /** A trace id carried: thirty-two hexadecimal digits, not all of them zero. */
        val TRACE_ID = Regex("(?!0{32})[0-9a-f]{32}")

        val CONSENTED_SCOPES = listOf("openid", "email")

        /** TOTP enabled and required, so a sign-up enrolls one and a sign-in is challenged for it. */
        val REQUIRED_TOTP = mapOf("mfa" to mapOf("required" to true, "totp" to mapOf("enabled" to true)))
    }
}
