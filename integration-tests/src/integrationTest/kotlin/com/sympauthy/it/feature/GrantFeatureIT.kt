package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminGrantSummaryResource
import com.sympauthy.api.client.model.AdminRevokeGrantsInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import java.util.UUID

/**
 * Feature scenario — **every token of an authorization is issued under one grant, and a revocation reaches the
 * grant rather than one token, whether the client revokes one of its tokens or an administrator revokes the
 * grant.**
 *
 * The first scenario signs a person up, exchanges the code and refreshes twice: every access token issued
 * along the way is active, being under the one grant the authorization opened. The client then revokes one
 * token — the latest access token or the refresh token — and the grant goes with it: every access token of the
 * grant introspects as inactive, and where an access token was revoked, the refresh token is refused at the next
 * refresh.
 *
 * The second has a person sign up through a client and sign in through it again, as from a laptop and then a
 * phone: two grants of the same client. An administrator lists the grants of the client before the phone
 * signs in, which holds the laptop's alone, and revokes it by its identifier: one grant is revoked, the
 * laptop's refresh token is refused, and the phone's still refreshes.
 *
 * Source: [sympauthy#584](https://github.com/sympauthy/sympauthy/issues/584),
 * [sympauthy#653](https://github.com/sympauthy/sympauthy/issues/653),
 * [sympauthy#680](https://github.com/sympauthy/sympauthy/issues/680), and
 * [RFC 7009 §2.1](https://datatracker.ietf.org/doc/html/rfc7009#section-2.1), which lets the server revoke
 * the tokens of the same grant as the one presented — the refresh token when an access token is presented.
 */
@Tag("feature")
class GrantFeatureIT : AbstractSympauthyIT() {

    /** The token of the grant the client presents for revocation. */
    enum class RevokedToken(private val label: String) {
        LATEST_ACCESS_TOKEN("the latest access token"),
        REFRESH_TOKEN("the refresh token");

        override fun toString(): String = label
    }

    @ParameterizedTest(name = "revoking {1} revokes the grant it was issued under on {0}")
    @MethodSource("revokedTokensAcrossDatabases")
    fun revokingATokenRevokesTheGrantItWasIssuedUnder(database: Database, revokedToken: RevokedToken) {
        withRefreshedGrant(database) { sympauthy, registry, refreshToken, accessTokens ->
            val revoked = when (revokedToken) {
                RevokedToken.LATEST_ACCESS_TOKEN -> accessTokens.last()
                RevokedToken.REFRESH_TOKEN -> refreshToken
            }

            revoke(sympauthy, revoked, registry)

            if (revokedToken == RevokedToken.LATEST_ACCESS_TOKEN) {
                assertRefreshRefused(
                    sympauthy, registry, refreshToken, 400, "invalid_grant",
                    "the refresh token of a grant revoked through $revokedToken must be refused",
                )
            }
            accessTokens.forEachIndexed { index, accessToken ->
                assertEquals(
                    false, introspect(sympauthy, accessToken, registry).active,
                    "access token $index must be revoked with the grant it was issued under",
                )
            }
        }
    }

    @ParameterizedTest(name = "an administrator revokes one grant of a person and leaves the other on {0}")
    @EnumSource(Database::class)
    fun administratorRevokesOneGrantOfAPersonAndLeavesTheOther(database: Database) {
        withAdminAndApp(database) { sympauthy, admin, app ->
            val adminToken = signUpFirstAdmin(sympauthy, admin, ADMIN_EMAIL)
            val laptop = signUpAndExchange(sympauthy, app)
            val laptopGrant = listGrants(sympauthy, adminToken, mapOf("client" to app.clientId())).single()
            val phone = exchange(
                sympauthy, app,
                app.newFlow().withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }.run(),
            )

            assertEquals(1, revokeGrant(sympauthy, adminToken, laptopGrant.grantId), "one grant should be revoked")

            assertRefreshRefused(
                sympauthy, app, checkNotNull(laptop.refreshToken), 400, "invalid_grant",
                "the refresh token of the revoked grant must be refused",
            )
            refresh(sympauthy, app, checkNotNull(phone.refreshToken))
        }
    }

    /**
     * Signs a person up through a confidential client, exchanges the code and refreshes twice, asserts that
     * every access token issued along the way is active, and runs [block] with the refresh token and those
     * access tokens, the one the exchange issued first.
     */
    private fun withRefreshedGrant(
        database: Database,
        block: (SympauthyContainer, InteractiveFlowRegistry, String, List<String>) -> Unit,
    ) {
        val confidentialClient = Client.confidentialClient(clientId, CLIENT_SECRET)

        withContainer(database, REFRESH_ENABLED, confidentialClient, REFRESHABLE_SCOPES) { sympauthy, registry ->
            val tokens = signUpAndExchange(sympauthy, registry)
            val refreshToken = checkNotNull(tokens.refreshToken) { "refresh-enabled should yield a refresh token" }
            val accessTokens = listOf(tokens.accessToken) +
                List(2) { refresh(sympauthy, registry, refreshToken).accessToken }

            accessTokens.forEachIndexed { index, accessToken ->
                assertEquals(
                    true, introspect(sympauthy, accessToken, registry).active,
                    "access token $index of the grant should introspect as active",
                )
            }
            block(sympauthy, registry, refreshToken, accessTokens)
        }
    }

    /**
     * Starts a container holding the admin client of [admin] and the confidential client of [app], whose grants
     * refresh, and runs [block] against it.
     */
    private fun withAdminAndApp(
        database: Database,
        block: (SympauthyContainer, InteractiveFlowRegistry, InteractiveFlowRegistry) -> Unit,
    ) {
        database.createFixture().use { fixture ->
            InteractiveFlowRegistry.forClient(Client.publicClient(ADMIN_CLIENT_ID)).use { admin ->
                InteractiveFlowRegistry.forClient(Client.confidentialClient(APP_CLIENT_ID, CLIENT_SECRET))
                    .withFlowId(APP_FLOW_ID)
                    .withScopes(*REFRESHABLE_SCOPES.toTypedArray())
                    .use { app ->
                        container(fixture, config(app) and REFRESH_ENABLED, admin, app)
                            .withAdmin()
                            .withAdminClient(admin, "openid", "admin:grants:read", "admin:grants:write")
                            .use { sympauthy -> withStartedContainer(sympauthy) { block(it, admin, app) } }
                    }
            }
        }
    }

    private fun listGrants(
        sympauthy: SympauthyContainer,
        token: String,
        filter: Map<String, String>,
    ): List<AdminGrantSummaryResource> = withApiClient(sympauthy, token = token) { ctx ->
        ctx.getBean(AdminApi::class.java).listGrants(filter = filter.toMutableMap()).block()
    }?.grants ?: fail("the grants should be listed")

    /** Revokes the grant [grantId] by its identifier, and answers how many grants were revoked. */
    private fun revokeGrant(sympauthy: SympauthyContainer, token: String, grantId: UUID): Int =
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java)
                .revokeGrants(AdminRevokeGrantsInputResource(grantIds = listOf(grantId)))
                .block()
        }?.grantsRevoked ?: fail("revoking grant $grantId should answer how many grants were revoked")

    private companion object {
        const val CLIENT_SECRET = "grant-feature-secret-value"
        const val ADMIN_CLIENT_ID = "admin-console"
        const val ADMIN_EMAIL = "admin@example.com"
        const val APP_CLIENT_ID = "app"
        const val APP_FLOW_ID = "app-flow"
        val REFRESH_ENABLED = mapOf("auth" to mapOf("token" to mapOf("refresh-enabled" to true)))

        @JvmStatic
        fun revokedTokensAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database ->
                RevokedToken.entries.map { revokedToken -> Arguments.of(database, revokedToken) }
            }
    }
}
