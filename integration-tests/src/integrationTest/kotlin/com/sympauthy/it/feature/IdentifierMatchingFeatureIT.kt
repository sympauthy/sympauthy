package com.sympauthy.it.feature

import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.TokenResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.FlowException
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource

/**
 * Feature scenario — **a person signs in with any identifier claim the deployment names, in any spelling, and a
 * value belongs to one account across the whole set, in the spelling its owner chose.**
 *
 * `auth.identifier-claims` is a list, here `[email, preferred_username]`, so an account collects both at sign-up.
 * One signed up as ` Ada@Example.COM ` with the username `Ada.Lovelace` publishes `Ada@Example.COM` and
 * `Ada.Lovelace` back, trimmed and otherwise untouched. It is then reached by `ADA@EXAMPLE.COM`, by
 * `ada@example.com` padded with spaces, and by `ADA.LOVELACE`: the person types one login, and the server matches
 * that single value against every claim of the set, folded the same way whatever the claim's type. Every sign-in
 * lands on the same account, which is what the `sub` of each id token asserts — the token is verified against the
 * server's own key set, so it is the server's answer and not the driver's.
 *
 * The other half is what makes the first worth anything: a value belongs to one account across the whole set, in
 * every spelling, rather than within one claim. A second sign-up offering the first account's address in another
 * spelling, its username in another spelling, or its address as a username, is refused, and the address still
 * reaches the first account under its own password. The second sign-up types another password, so an account that
 * did come out of it could not be mistaken for the first. Allowing any of the three would leave one login matching
 * a row of each account, and the server answers one of them, so the owner of a value could be signed in against
 * somebody else.
 *
 * No unit test reaches this. A row is found by a key it carries beside the value it publishes, so nothing has to
 * rewrite what somebody typed in order to recognise them. That a differently spelled login still matches is decided
 * in a query against a column nothing publishes, the account it resolves to is proved by a signed token minted at
 * the end of another complete flow, and a second sign-up losing to the first is a third.
 *
 * Source: [sympauthy#479](https://github.com/sympauthy/sympauthy/issues/479) and
 * [sympauthy#488](https://github.com/sympauthy/sympauthy/issues/488), and `docs/design/identifier-claims.md`.
 */
@Tag("feature")
class IdentifierMatchingFeatureIT : AbstractSympauthyIT() {

    /** What a second sign-up offers, of the values the first account holds, beside a value of its own. */
    enum class Crossing(private val label: String, val email: String, val username: String) {
        ADDRESS_IN_ANOTHER_SPELLING("the address in another spelling", LOWERED, OTHER_USERNAME),
        USERNAME_IN_ANOTHER_SPELLING("the username in another spelling", OTHER_EMAIL, LOWERED_USERNAME),
        ADDRESS_AS_A_USERNAME("the address as a username", OTHER_EMAIL, LOWERED);

        override fun toString(): String = label
    }

    @ParameterizedTest(name = "any identifier claim reaches its account in any spelling on {0}")
    @EnumSource(Database::class)
    fun anyIdentifierClaimReachesItsAccountInAnySpelling(database: Database) {
        withContainer(database, extraConfig = twoIdentifierClaims(), scopes = SCOPES) { sympauthy, registry ->
            val tokens = signUpFirstAccount(sympauthy, registry)
            val account = subjectOf(sympauthy, tokens.idToken)

            val stored = withApiClient(sympauthy, token = tokens.accessToken) { ctx ->
                ctx.getBean(OpenidApi::class.java).getUserInfo().block()
            }
            requireNotNull(stored) { "userinfo returned an empty body" }
            assertEquals(
                WRITTEN, stored["email"],
                "the address comes back as it was written, trimmed and otherwise untouched",
            )
            assertEquals(
                WRITTEN_USERNAME, stored["preferred_username"],
                "the username keeps the capitalisation its owner chose",
            )

            assertEquals(
                account, subjectOf(sympauthy, signIn(sympauthy, registry, SHOUTED)),
                "a third spelling of the address reaches the account that owns it",
            )
            assertEquals(
                account, subjectOf(sympauthy, signIn(sympauthy, registry, "  $LOWERED  ")),
                "a login padded with whitespace reaches the same account",
            )
            assertEquals(
                account, subjectOf(sympauthy, signIn(sympauthy, registry, SHOUTED_USERNAME)),
                "the username, in another spelling, reaches the same account and not a second one",
            )
        }
    }

    @ParameterizedTest(name = "a second account cannot take {1} on {0}")
    @MethodSource("crossingsAcrossDatabases")
    fun secondAccountCannotTakeAValueTheSetHolds(database: Database, crossing: Crossing) {
        withContainer(database, extraConfig = twoIdentifierClaims(), scopes = SCOPES) { sympauthy, registry ->
            val account = subjectOf(sympauthy, signUpFirstAccount(sympauthy, registry).idToken)

            val second = registry.newFlow()
                .withSignUpHandler {
                    credentials(crossing.email, OTHER_PASSWORD) + mapOf("preferred_username" to crossing.username)
                }

            assertThrows<FlowException>("the sign-up must not complete") { second.run() }

            assertEquals(
                account, subjectOf(sympauthy, signIn(sympauthy, registry, LOWERED, DEFAULT_PASSWORD)),
                "the address still reaches the account that owns it, under its own password",
            )
        }
    }

    /** Signs up the account every scenario here matches against, and exchanges the code it yields. */
    private fun signUpFirstAccount(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): TokenResource {
        val signedUp = registry.newFlow()
            .withSignUpHandler { credentials(PADDED) + mapOf("preferred_username" to WRITTEN_USERNAME) }
            .run()
        return exchange(sympauthy, registry, signedUp)
    }

    /**
     * The base configuration's one identifier claim, plus a second of another type, and the scopes they are
     * published under. The base configuration allows the client `openid` alone and defaults it to the same, so both
     * lists are overridden with the three.
     */
    private fun twoIdentifierClaims(): Map<String, Any> = mapOf(
        "auth" to mapOf("identifier-claims" to listOf("email", "preferred_username")),
        "claims" to mapOf("preferred_username" to mapOf("enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
    )

    private companion object {

        /**
         * One address in the spellings this scenario types it in. [WRITTEN] is what the person wrote, so it is what
         * the row holds and what userinfo answers; the rest are the same identity spelled otherwise, and each of
         * them has to reach the account [WRITTEN] opened.
         *
         * None of them is what the row is found by. That is a hash of the folded value, which no column holds as
         * text and no reader is ever answered with.
         */
        const val WRITTEN = "Ada@Example.COM"
        const val PADDED = " $WRITTEN "
        const val LOWERED = "ada@example.com"
        const val SHOUTED = "ADA@EXAMPLE.COM"

        /** One username, in the spellings this scenario types it in. [WRITTEN_USERNAME] is the stored one. */
        const val WRITTEN_USERNAME = "Ada.Lovelace"
        const val LOWERED_USERNAME = "ada.lovelace"
        const val SHOUTED_USERNAME = "ADA.LOVELACE"

        const val OTHER_PASSWORD = "0therP@ssw0rd!!"
        const val OTHER_EMAIL = "grace@example.com"
        const val OTHER_USERNAME = "grace.hopper"

        val SCOPES = listOf("openid", "email", "profile")

        @JvmStatic
        fun crossingsAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database -> Crossing.entries.map { Arguments.of(database, it) } }
    }
}
