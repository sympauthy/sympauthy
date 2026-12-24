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
import com.sympauthy.it.AuditLogRecord.Companion.LOGOFF
import com.sympauthy.it.AuditLogRecord.Companion.LOGON
import com.sympauthy.it.AuditLogRecord.Companion.REMOVE_PRIVILEGES
import com.sympauthy.it.AuditLogRecord.Companion.UPDATE_USER
import com.sympauthy.it.Database
import com.sympauthy.it.MockCollector
import com.sympauthy.it.assertOAuthError
import com.sympauthy.it.credentials
import com.sympauthy.it.httpGet
import com.sympauthy.it.httpPostForm
import com.sympauthy.it.query
import com.sympauthy.it.requireIdToken
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import com.sympauthy.testcontainers.flow.Totp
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
 * Feature scenario — **every security event the server records reaches its collector as a log record of the scope
 * `com.sympauthy.audit` carrying the OCSF event, and what is not a security event reaches it as nothing.**
 *
 * Each scenario exports to a mock collector that keeps the records of that scope. A sign-up enrolling a second
 * factor is a Create, an Update naming the address, an Enable MFA Factors and a Logon, all of one change; a sign-in
 * with the password and a TOTP is one Logon with `is_mfa`, the account, the grant it opened as its `session` — the
 * `sid` of the id token — where the request came from, and the request's trace. A sign-up skipping an optional
 * enrollment is a Logon whose `is_mfa` is false, as nothing proved a second factor.
 *
 * A wrong password for an account is a failed Logon naming it, with no actor; a sign-in for an identifier
 * no account has records nothing. A revocation through the revocation endpoint and a logout are each a Logoff naming
 * the person and the client, and an administrator revoking two grants is a Logoff for each, naming the administrator
 * and sharing one correlation id. A consent is an Assign Privileges the first time and nothing the second, and its
 * revocation by an administrator a Remove Privileges naming them. A client sending a wrong secret is a failed Logon
 * naming the client, and one naming no configured client records nothing; nor do a code exchange, a refresh, an
 * introspection, a `/userinfo` call or a `client_credentials` token.
 *
 * Source: [#310](https://github.com/sympauthy/sympauthy/issues/310), and `docs/design/audit.md`.
 */
@Tag("feature")
class AuditRecordFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a sign-up and a sign-in are each recorded as they complete on {0}")
    @EnumSource(Database::class)
    fun signUpAndASignInAreEachRecordedAsTheyComplete(database: Database) {
        MockCollector().use { collector ->
            withContainer(database, collector.config() and ADMIN_TURNED_OFF and REQUIRED_TOTP) { sympauthy, registry ->
                var secret = ""
                val signedUp = registry.newFlow()
                    .withSignUpHandler { credentials() }
                    .withTotpEnrollmentHandler { data -> Totp.code(data.secret().also { secret = it }) }
                    .run()
                val userId = subjectOf(sympauthy, exchange(sympauthy, registry, signedUp).idToken)

                val signUp = collector.awaitRecords(listOf(CREATE_USER, UPDATE_USER, ENABLE_MFA_FACTORS, LOGON))
                assertEquals(1, signUp.map { it["metadata.correlation_uid"] }.distinct().size, "one change: $signUp")
                signUp.forEach { assertEquals(userId, it["user.uid"], "every event names the account: $it") }
                assertEquals(
                    listOf("email"),
                    signUp.single { it.eventName == UPDATE_USER }["unmapped.claims_changed"],
                    "the Update names the claim the person gave, and not its value",
                )
                assertEquals(
                    true,
                    signUp.single { it.eventName == LOGON }["is_mfa"],
                    "the TOTP enrolled proved a second factor",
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

                val logon = collector.awaitRecords(listOf(LOGON), since).single()
                assertEquals(true, logon["is_mfa"], "a second factor was proven")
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
            }
        }
    }

    @ParameterizedTest(name = "a sign-up skipping an optional enrollment is a Logon proving no second factor on {0}")
    @EnumSource(Database::class)
    fun signUpSkippingAnOptionalEnrollmentIsALogonProvingNoSecondFactor(database: Database) {
        MockCollector().use { collector ->
            withContainer(database, collector.config() and ADMIN_TURNED_OFF and OPTIONAL_TOTP) { sympauthy, registry ->
                val userId = subjectOf(sympauthy, signUpAndExchange(sympauthy, registry).idToken)

                val logon = collector.awaitRecords(listOf(CREATE_USER, UPDATE_USER, LOGON)).single {
                    it.eventName == LOGON
                }
                assertEquals(userId, logon["user.uid"], "the Logon names the account")
                assertEquals(false, logon["is_mfa"], "the enrollment skipped proved no second factor")
            }
        }
    }

    @ParameterizedTest(name = "a refused sign-in is recorded only against an account on {0}")
    @EnumSource(Database::class)
    fun refusedSignInIsRecordedOnlyAgainstAnAccount(database: Database) {
        MockCollector().use { collector ->
            withContainer(database, collector.config() and ADMIN_TURNED_OFF) { sympauthy, registry ->
                val userId = subjectOf(sympauthy, signUpAndExchange(sympauthy, registry).idToken)
                collector.awaitRecords(listOf(CREATE_USER, UPDATE_USER, LOGON))
                val since = collector.records.size

                refuseSignIn(sympauthy, registry, DEFAULT_EMAIL, "not-the-password")
                refuseSignIn(sympauthy, registry, "nobody@example.com", DEFAULT_PASSWORD)
                signIn(sympauthy, registry, DEFAULT_EMAIL)

                val logons = collector.awaitRecords(listOf(LOGON, LOGON), since)
                val failed = logons.single { it["status_id"] == 2L }
                assertEquals("INVALID_CREDENTIALS", failed["status_detail"])
                assertEquals(userId, failed["user.uid"], "the failed Logon names the account")
                assertEquals(DEFAULT_EMAIL, failed["user.name"], "the failed Logon names it as typed")
                assertNull(failed["actor"], "whoever sent a refused request has proven to be nobody")
            }
        }
    }

    @ParameterizedTest(name = "a revoked grant is recorded as a Logoff naming who revoked it on {0}")
    @EnumSource(Database::class)
    fun revokedGrantIsRecordedAsALogoffNamingWhoRevokedIt(database: Database) {
        MockCollector().use { collector ->
            withExportingAdminAndApp(database, collector, REFRESHABLE_SCOPES) { sympauthy, admin, app ->
                val adminToken = signUpFirstAdmin(sympauthy, admin)
                val adminId = SignedJWT.parse(adminToken).jwtClaimsSet.subject
                val first = signUpAndExchange(sympauthy, app)
                val userId = subjectOf(sympauthy, first.idToken)
                val (revoked, loggedOut, last) = List(3) { signInAndExchange(sympauthy, app) }

                revoke(sympauthy, checkNotNull(revoked.refreshToken), app)
                val logout = httpGet(
                    checkNotNull(discovery(sympauthy).endSessionEndpoint) + "?" + query(
                        mapOf(
                            "id_token_hint" to requireIdToken(loggedOut.idToken),
                            "post_logout_redirect_uri" to SIGNED_OUT_URI,
                        ),
                    ),
                )
                assertEquals(303, logout.statusCode(), "the logout should succeed, body=${logout.body()}")
                val byAdmin = listOf(first, last).map { sidOf(sympauthy, it.idToken) }
                revokeGrants(sympauthy, adminToken, byAdmin.map(UUID::fromString))

                val logoffs = collector.awaitRecords(List(4) { LOGOFF }, about = { it.eventName == LOGOFF })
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
    fun consentIsRecordedWhereItWidensAndWhereItIsRevoked(database: Database) {
        MockCollector().use { collector ->
            withExportingAdminAndApp(database, collector, CONSENTED_SCOPES) { sympauthy, admin, app ->
                val adminToken = signUpFirstAdmin(sympauthy, admin)
                val adminId = SignedJWT.parse(adminToken).jwtClaimsSet.subject
                val userId = subjectOf(sympauthy, signUpAndExchange(sympauthy, app).idToken)
                val person: (AuditLogRecord) -> Boolean = { it["user.uid"] == userId }

                val assigned = collector.awaitRecords(
                    listOf(CREATE_USER, UPDATE_USER, ASSIGN_PRIVILEGES, LOGON), about = person,
                ).single { it.eventName == ASSIGN_PRIVILEGES }
                assertTrue(
                    (assigned["privileges"] as List<*>).contains("email"),
                    "the Assign Privileges names the scopes consented: $assigned",
                )
                assertEquals(userId, assigned["actor.user.uid"], "the person consented: $assigned")

                val since = collector.records.size
                signInAndExchange(sympauthy, app)
                collector.awaitRecords(listOf(LOGON), since, person)

                val beforeRevocation = collector.records.size
                withApiClient(sympauthy, token = adminToken) { ctx ->
                    val admin = ctx.getBean(AdminApi::class.java)
                    val consent = admin.listConsents(UUID.fromString(userId), filter = mutableMapOf()).block()
                        ?.consents
                        ?.single { it.audienceId == AUDIENCE }
                        ?: fail("the consent of $userId for $AUDIENCE should be listed")
                    admin.revokeConsent(UUID.fromString(userId), consent.consentId).block()
                }
                val removed = collector.awaitRecords(
                    listOf(REMOVE_PRIVILEGES, LOGOFF, LOGOFF), beforeRevocation, person,
                ).single { it.eventName == REMOVE_PRIVILEGES }
                assertEquals(assigned["privileges"], removed["privileges"], "the scopes whose consent was revoked")
                assertEquals(adminId, removed["actor.user.uid"], "the administrator revoked it: $removed")
            }
        }
    }

    @ParameterizedTest(name = "a client failing to authenticate is recorded and a token request is not on {0}")
    @EnumSource(Database::class)
    fun clientFailingToAuthenticateIsRecordedAndATokenRequestIsNot(database: Database) {
        MockCollector().use { collector ->
            val exported = collector.config() and ADMIN_TURNED_OFF and REFRESH_ENABLED
            withContainer(database, exported, confidentialClient(), REFRESHABLE_SCOPES) { sympauthy, registry ->
                val tokens = signUpAndExchange(sympauthy, registry)
                collector.awaitRecords(listOf(CREATE_USER, UPDATE_USER, LOGON))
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

                val logons = collector.awaitRecords(listOf(LOGON, LOGON), since)
                val failed = logons.single { it["status_id"] == 2L }
                assertEquals("INVALID_CREDENTIALS", failed["status_detail"])
                assertEquals(clientId, failed["user.uid"], "the failed Logon names the client")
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
        withApiClient(sympauthy, state = authorizationState(sympauthy, registry)) { ctx ->
            assertThrows<HttpClientResponseException>("the sign-in of $login should be refused") {
                ctx.getBean(FlowApi::class.java).signIn(SignInInputResource(login = login, password = password)).block()
            }
        }
    }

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
     * [withAdminAndApp] exporting to [collector], where the app's grants refresh, its authorization asks for
     * [scopes], and a person signed out through it is sent back to [SIGNED_OUT_URI].
     */
    private fun withExportingAdminAndApp(
        database: Database,
        collector: MockCollector,
        scopes: List<String>,
        block: (SympauthyContainer, InteractiveFlowRegistry, InteractiveFlowRegistry) -> Unit,
    ) = withAdminAndApp(
        database, "openid", "admin:grants:write", "admin:consent:read", "admin:consent:write",
        appConfig = REFRESH_ENABLED and collector.config() and mapOf(
            "clients" to mapOf(APP_CLIENT_ID to mapOf("allowed-post-logout-redirect-uris" to listOf(SIGNED_OUT_URI))),
        ),
        appScopes = scopes,
        block = block,
    )

    private companion object {
        /** The audience every client but the administration's belongs to where none is named. */
        const val AUDIENCE = "default"

        /** A trace id carried: thirty-two hexadecimal digits, not all of them zero. */
        val TRACE_ID = Regex("(?!0{32})[0-9a-f]{32}")

        val CONSENTED_SCOPES = listOf("openid", "email")

        /** TOTP enabled and required, so a sign-up enrolls one and a sign-in is challenged for it. */
        val REQUIRED_TOTP = mapOf("mfa" to mapOf("required" to true, "totp" to mapOf("enabled" to true)))

        /** TOTP enabled and not required, so a sign-up is offered an enrollment the flow driver skips. */
        val OPTIONAL_TOTP = mapOf("mfa" to mapOf("required" to false, "totp" to mapOf("enabled" to true)))
    }
}
