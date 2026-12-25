package com.sympauthy.it.security

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.model.AdminConsentResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.acceptingConsent
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Security scenario — **a grant rests on the consent it was opened under, and revoking one consent reaches no grant
 * opened under another.**
 *
 * Risk: a refresh reading a consent other than the one its grant was opened under keeps a client refreshing after the
 * person's consent to it was revoked, or cuts off a client whose consent nobody touched.
 *
 * A person signs up through a first-party client of an `automatic` audience, then signs in through a third-party
 * client of the same audience and accepts `email` on its consent page; each client holds a refresh token. An
 * administrator revokes the audience's consent: the first-party client's refresh is refused with `invalid_grant`,
 * and the third-party client's still succeeds. The administrator then revokes the third-party client's consent, and
 * its refresh is refused too.
 *
 * Source: [sympauthy#906](https://github.com/sympauthy/sympauthy/issues/906) — the consents a grant rests on,
 * observed on a running server.
 */
@Tag("security")
class GrantRestsOnItsConsentSecurityIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "revoking a consent refuses the refresh of the grants opened under it alone on {0}")
    @EnumSource(Database::class)
    fun revokingAConsentRefusesTheRefreshOfTheGrantsOpenedUnderItAlone(database: Database) {
        withCustomContainer(
            database,
            listOf(
                { registry(Client.publicClient(ADMIN_CLIENT_ID)) },
                { registry(Client.confidentialClient(APP_CLIENT_ID, CLIENT_SECRET), SCOPES, APP_FLOW_ID) },
                { registry(Client.confidentialClient(PARTNER_CLIENT_ID, CLIENT_SECRET), SCOPES, PARTNER_FLOW_ID) },
            ),
            build = { fixture, (admin, app, partner) ->
                val config = config(app, SCOPES) and config(partner, SCOPES) and thirdParty(partner) and
                    FIRST_PARTY_CONSENT_AUTOMATIC and REFRESH_ENABLED
                container(fixture, config, admin, app, partner)
                    .withAdmin()
                    .withAdminClient(admin, "openid", "admin:consent:read", "admin:consent:write")
            },
        ) { sympauthy, (admin, app, partner) ->
            val adminToken = signUpFirstAdmin(sympauthy, admin)
            val appTokens = signUpAndExchange(sympauthy, app)
            val userId = UUID.fromString(subjectOf(sympauthy, appTokens.idToken))
            val asked = mutableListOf<String>()
            val partnerTokens = exchange(
                sympauthy, partner,
                partner.newFlow()
                    .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
                    .acceptingConsent(asked)
                    .run(),
            )
            assertEquals(listOf("email"), asked, "the third-party client should be asked on its consent page")
            val appRefreshToken = checkNotNull(appTokens.refreshToken)
            var partnerRefreshToken = checkNotNull(partnerTokens.refreshToken)

            revokeConsent(sympauthy, adminToken, userId) { it.client == null }
            assertRefreshRefused(
                sympauthy, app, appRefreshToken, 400, "invalid_grant",
                "a grant opened under the audience's consent should not refresh once it is revoked",
            )
            val refreshed = refresh(sympauthy, partner, partnerRefreshToken)
            assertNotNull(refreshed.accessToken, "the third-party client's own consent was not revoked")
            partnerRefreshToken = refreshed.refreshToken ?: partnerRefreshToken

            revokeConsent(sympauthy, adminToken, userId) { it.client != null }
            assertRefreshRefused(
                sympauthy, partner, partnerRefreshToken, 400, "invalid_grant",
                "a grant opened under the third-party client's consent should not refresh once it is revoked",
            )
        }
    }

    /**
     * Revokes, as the administrator holding [adminToken], the one active consent of [userId] that [which] picks out.
     */
    private fun revokeConsent(
        sympauthy: SympauthyContainer,
        adminToken: String,
        userId: UUID,
        which: (AdminConsentResource) -> Boolean,
    ) {
        withApiClient(sympauthy, token = adminToken) { ctx ->
            val adminApi = ctx.getBean(AdminApi::class.java)
            val consent = adminApi.listConsents(userId, filter = mutableMapOf()).block()
                ?.consents
                ?.single { it.revokedAt == null && which(it) }
                ?: error("the consents of $userId should be listed")
            adminApi.revokeConsent(userId, consent.consentId).block()
        }
    }

    private companion object {
        const val PARTNER_CLIENT_ID = "partner"
        const val PARTNER_FLOW_ID = "partner-flow"
        val SCOPES = REFRESHABLE_SCOPES + "email"
    }
}
