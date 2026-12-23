package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminUserDetailResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **an administrator reads when a person last authenticated and last had a grant
 * refreshed.**
 *
 * A person signs up through a client: their last authentication is on record, and no refresh is. The client
 * refreshes, which moves the last refresh and leaves the last authentication where it was. Signing in again
 * moves the last authentication and leaves the last refresh. The sequence is what takes the whole instance: the
 * flow and the token endpoint write the dates, and the admin API reads them back.
 *
 * Source: [sympauthy#677](https://github.com/sympauthy/sympauthy/issues/677).
 */
@Tag("feature")
class UserLastActivityFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "the last dates of a person follow what they do on {0}")
    @EnumSource(Database::class)
    fun lastDatesOfAPersonFollowWhatTheyDo(database: Database) {
        withAdminAndApp(
            database, "openid", "admin:users:read",
            appConfig = REFRESH_ENABLED,
            appScopes = REFRESHABLE_SCOPES,
        ) { sympauthy, admin, app ->
            val adminToken = signUpFirstAdmin(sympauthy, admin)
            val tokens = signUpAndExchange(sympauthy, app)
            val userId = userIdOf(sympauthy, adminToken, DEFAULT_EMAIL)

            val signedUp = getUser(sympauthy, adminToken, userId)
            assertNotNull(signedUp.lastAuthenticatedAt, "signing up should record the last authentication")
            assertNull(signedUp.lastRefreshedAt, "nothing has been refreshed yet")

            refresh(sympauthy, app, checkNotNull(tokens.refreshToken))
            val afterRefresh = getUser(sympauthy, adminToken, userId)
            assertNotNull(afterRefresh.lastRefreshedAt, "a refresh should move the last refresh")
            assertEquals(
                signedUp.lastAuthenticatedAt,
                afterRefresh.lastAuthenticatedAt,
                "a refresh is a client acting alone, so the last authentication should stay",
            )

            signInAndExchange(sympauthy, app)
            val signedInAgain = getUser(sympauthy, adminToken, userId)
            assertTrue(
                checkNotNull(signedInAgain.lastAuthenticatedAt).isAfter(signedUp.lastAuthenticatedAt),
                "a second sign-in should move the last authentication",
            )
            assertEquals(
                afterRefresh.lastRefreshedAt,
                signedInAgain.lastRefreshedAt,
                "a sign-in should leave the last refresh",
            )
        }
    }

    private fun userIdOf(sympauthy: SympauthyContainer, token: String, email: String): UUID =
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).listUsers(filter = mutableMapOf(), q = email).block()
        }?.users?.single()?.userId ?: fail("$email should be found")

    private fun getUser(sympauthy: SympauthyContainer, token: String, userId: UUID): AdminUserDetailResource =
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).getUser(userId).block()
        } ?: fail("user $userId should be read")
}
