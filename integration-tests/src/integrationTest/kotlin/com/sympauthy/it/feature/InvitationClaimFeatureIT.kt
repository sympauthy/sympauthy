package com.sympauthy.it.feature

import com.nimbusds.jose.util.JSONObjectUtils
import com.sympauthy.api.client.api.ClientApi
import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.ClientCreateInvitationInputResource
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.fail
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource

/**
 * Feature scenario — **an invitation pre-assigns claim values to the account it opens: the person redeeming it
 * is held to a value it locks and offered one it leaves unlocked, whoever created it.**
 *
 * An invitation pre-assigning `jane@enterprise.com` to `email` is created by a client holding `invitations:write`
 * through the client API, or declared by the configuration and written by the bootstrap; [Creator] is which.
 *
 * Where it locks the address, the sign-up step answers it locked, with its value and no suggestion. A sign-up
 * submitting another address is refused under `flow.claims.invalid`, the refusal naming `email` under
 * `flow.claims.locked`, and one submitting the invited address in another case goes through. The account is then
 * reached by the invited address, and publishes it in the invitation's spelling rather than the typed one. Where
 * another account already holds the address a configured invitation locks, the sign-up fails the session under
 * `flow.sign_up.locked_claim_taken` instead, since nothing the person changes on the page gets them past it.
 *
 * Where it leaves the address unlocked, the sign-up step answers it unlocked, with the invitation's value as its
 * suggestion. A sign-up leaving the address out is refused under `flow.password.sign_up.missing_claim`, and one
 * submitting another address ends on an account holding that one.
 *
 * A configured invitation pre-assigning `Jane` to `given_name`, a claim collected on consent to `profile` and not
 * required, proposes the value rather than writing it. The sign-up goes on to the claims step though no required
 * claim is missing, and the step answers `given_name` uncollected, with the invitation's value as its suggestion.
 * Whatever the person answers there, another name or none, the flow completes, and the account is read back
 * holding that answer rather than the invitation's.
 *
 * The sequence is what takes the whole instance: the client API or the bootstrap writes the invitation, the
 * authorization binds it, the flow's steps enforce or propose its values, and the account is read back through
 * `/userinfo` at the end of a second flow.
 *
 * Source: [sympauthy#265](https://github.com/sympauthy/sympauthy/issues/265),
 * [sympauthy#795](https://github.com/sympauthy/sympauthy/issues/795) and
 * [sympauthy#838](https://github.com/sympauthy/sympauthy/issues/838), and `docs/design/claims.md`.
 */
@Tag("feature")
class InvitationClaimFeatureIT : AbstractSympauthyIT() {

    /** Who created the invitation pre-assigning the address. */
    enum class Creator(private val label: String) {
        CLIENT("a client"),
        CONFIGURATION("the configuration");

        override fun toString(): String = label
    }

    /** What the person answers on the claims step for the name an invitation proposes, and what is kept of it. */
    enum class NameAnswer(private val label: String, val submitted: Map<String, Any>, val kept: String?) {
        ANOTHER_NAME("another name", mapOf("given_name" to SUBMITTED_NAME), SUBMITTED_NAME),
        NO_NAME("no name", emptyMap(), null);

        override fun toString(): String = label
    }

    @ParameterizedTest(name = "an address locked by an invitation {1} created is held to, and kept as spelled on {0}")
    @MethodSource("creatorsAcrossDatabases")
    fun addressLockedByAnInvitationIsHeldToAndKeptAsSpelled(database: Database, creator: Creator) {
        withContainer(database, extraConfig = addressConfig(), scopes = ADDRESS_SCOPES) { sympauthy, registry ->
            val token = invitationToken(sympauthy, creator, locked = true)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val email = emailOnTheSignUpStep(flowApi)
                assertEquals(true, email.locked, "the sign-up step should answer the address locked")
                assertEquals(INVITED, email.value, "the sign-up step should answer the invited address")
                assertNull(email.suggestedValue, "a locked address is no suggestion")

                val refusal = assertThrows<HttpClientResponseException>("another address must be refused") {
                    flowApi.signUp(signUpInput(OTHER)).block()
                }
                assertError(refusal, 400, "flow.claims.invalid", "another address is refused on the step")
                assertEquals(
                    mapOf("email" to "flow.claims.locked"), propertyErrorsOf(refusal),
                    "the refusal should name the locked claim",
                )

                assertNotNull(
                    flowApi.signUp(signUpInput(INVITED_SHOUTED)).block()?.redirectUrl,
                    "the address in another case should be accepted",
                )
            }

            assertEquals(
                INVITED, signInThenReadUserInfo(sympauthy, registry, INVITED)?.get("email"),
                "the account should hold the address as the invitation spells it",
            )
        }
    }

    @ParameterizedTest(name = "an address locked by an invitation and held by another account fails the sign-up on {0}")
    @EnumSource(Database::class)
    fun addressLockedByAnInvitationAndHeldByAnotherAccountFailsTheSignUp(database: Database) {
        withContainer(database, extraConfig = addressConfig(), scopes = ADDRESS_SCOPES) { sympauthy, registry ->
            signUp(registry, INVITED)
            val token = invitationToken(sympauthy, Creator.CONFIGURATION, locked = true)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val redirect = flowApi.signUp(signUpInput(email = null)).block()?.redirectUrl
                assertTrue(
                    redirect?.startsWith("${registry.frontendUrl()}/error") == true,
                    "the session should fail, was: $redirect",
                )
                assertEquals("flow.sign_up.locked_claim_taken", flowApi.getError().block()?.errorCode)
            }
        }
    }

    @ParameterizedTest(name = "an address left unlocked by an invitation {1} created is suggested, another kept on {0}")
    @MethodSource("creatorsAcrossDatabases")
    fun addressLeftUnlockedByAnInvitationIsSuggestedAnotherKept(database: Database, creator: Creator) {
        withContainer(database, extraConfig = addressConfig(), scopes = ADDRESS_SCOPES) { sympauthy, registry ->
            val token = invitationToken(sympauthy, creator, locked = false)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val email = emailOnTheSignUpStep(flowApi)
                assertEquals(false, email.locked, "the sign-up step should answer the address unlocked")
                assertEquals(INVITED, email.suggestedValue, "the sign-up step should suggest the invited address")

                val refusal = assertThrows<HttpClientResponseException>("a missing address must be refused") {
                    flowApi.signUp(signUpInput(email = null)).block()
                }
                assertError(refusal, 400, "flow.password.sign_up.missing_claim", "the address is still required")

                assertNotNull(flowApi.signUp(signUpInput(OTHER)).block()?.redirectUrl)
            }

            assertEquals(
                OTHER, signInThenReadUserInfo(sympauthy, registry, OTHER)?.get("email"),
                "the account should hold the address the person submitted",
            )
        }
    }

    @ParameterizedTest(name = "a name an invitation proposes is suggested, and {1} is kept on {0}")
    @MethodSource("nameAnswersAcrossDatabases")
    fun nameAnInvitationProposesIsSuggestedAndTheAnswerIsKept(database: Database, answer: NameAnswer) {
        withContainer(database, extraConfig = nameConfig(), scopes = NAME_SCOPES) { sympauthy, registry ->
            val token = sympauthy.getBootstrapInvitationToken(NAME_INVITATION_ID)
            val state = authorizeWithInvitation(sympauthy, registry, token, "scope" to NAME_SCOPES.joinToString(" "))

            withApiClient(sympauthy, state = state) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val signedUp = flowApi.signUp(signUpInput(DEFAULT_EMAIL)).block()?.redirectUrl
                assertTrue(
                    signedUp?.startsWith("${registry.frontendUrl()}/collect-claims") == true,
                    "the sign-up should go on to the claims step, was: $signedUp",
                )

                val givenName = checkNotNull(flowApi.getCollectableClaims().block()?.claims)
                    .single { it.id == "given_name" }
                assertEquals(false, givenName.collected, "the invitation should not have written the name")
                assertNull(givenName.value, "the account should hold no name yet")
                assertEquals(PROPOSED_NAME, givenName.suggestedValue, "the step should suggest the invitation's name")

                val collected = flowApi.collectClaims(answer.submitted.toMutableMap()).block()?.redirectUrl
                assertTrue(
                    collected?.startsWith(registry.redirectUri()) == true,
                    "the flow should complete once the name is answered, was: $collected",
                )
            }

            assertEquals(
                answer.kept, signInThenReadUserInfo(sympauthy, registry, DEFAULT_EMAIL)?.get("given_name"),
                "the account should hold the name the person answered, and not the invitation's",
            )
        }
    }

    /**
     * The token of an invitation pre-assigning [INVITED] to `email`, locking it where [locked] holds, as [creator]
     * creates it: the client API answers it, and the bootstrap writes the configuration's at startup.
     */
    private fun invitationToken(sympauthy: SympauthyContainer, creator: Creator, locked: Boolean): String =
        when (creator) {
            Creator.CLIENT -> createClientInvitation(sympauthy, locked)
            Creator.CONFIGURATION -> sympauthy.getBootstrapInvitationToken(
                if (locked) LOCKED_INVITATION_ID else UNLOCKED_INVITATION_ID
            )
        }

    /** The token of the invitation [APP_CLIENT_ID] creates through the client API. */
    private fun createClientInvitation(sympauthy: SympauthyContainer, locked: Boolean): String =
        withApiClient(
            sympauthy,
            token = clientCredentialsToken(sympauthy, APP_CLIENT_ID, APP_CLIENT_SECRET, "invitations:write"),
        ) { ctx ->
            ctx.getBean(ClientApi::class.java).createInvitation1(
                ClientCreateInvitationInputResource(
                    claims = mutableMapOf("email" to INVITED),
                    lockedClaims = if (locked) mutableListOf("email") else null,
                )
            ).block()?.body()?.token
        } ?: fail("the client should create the invitation")

    /** The state an authorization request redeeming the invitation [token], with [params], is answered with. */
    private fun authorizeWithInvitation(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        token: String,
        vararg params: Pair<String, String>,
    ): String = withFlowClient(sympauthy) { flow ->
        internalState(flow.get(authorizeUrl(sympauthy, registry, mapOf("invitation_token" to token) + params)))
    }

    private fun emailOnTheSignUpStep(flowApi: FlowApi) =
        checkNotNull(flowApi.getSignUpConfiguration().block()?.password).identifierClaims.single { it.id == "email" }

    /**
     * The sign-up the generated resource carries: the password, and [email] where it is not null. The resource
     * serializes as its map alone, so the password goes in it too.
     */
    private fun signUpInput(email: String?) = SignUpInputResource(password = DEFAULT_PASSWORD).apply {
        put("password", DEFAULT_PASSWORD)
        email?.let { put("email", it) }
    }

    /** The code each refused property of [refusal] carries, by the path naming it. */
    private fun propertyErrorsOf(refusal: HttpClientResponseException): Map<String, String> {
        val body = JSONObjectUtils.parse(refusal.response.getBody(String::class.java).orElse("{}"))
        val properties = body["properties"] as? List<*> ?: emptyList<Any>()
        return properties.filterIsInstance<Map<*, *>>().associate { "${it["path"]}" to "${it["error_code"]}" }
    }

    /** What `/userinfo` answers once [email] signs in again through [registry]'s flow. */
    private fun signInThenReadUserInfo(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        email: String,
    ): Map<String, Any>? {
        val signedIn = registry.newFlow().withSignInHandler { Credentials.of(email, DEFAULT_PASSWORD) }.run()
        val tokens = exchange(sympauthy, registry, signedIn)
        return withApiClient(sympauthy, token = tokens.accessToken) { ctx ->
            ctx.getBean(OpenidApi::class.java).getUserInfo().block()
        }
    }

    /**
     * The `admin` keys are the ones the base configuration leaves out: a bootstrap invitation is created only on a
     * configuration reporting no error, and the server refuses to read the section as absent. The `default`
     * audience enables invitations, which an audience leaves off unless told to.
     */
    private fun invitationsEnabled(): Map<String, Any> = mapOf(
        "admin" to mapOf("enabled" to false, "integrated-ui" to false, "audience" to "default"),
        "audiences" to mapOf("default" to mapOf("invitation-enabled" to true)),
    )

    /**
     * A confidential client of the default audience holding `invitations:write`, two configured invitations
     * pre-assigning [INVITED] to `email`, one locking it and one not, and the `email` scope for the flow's client,
     * so that userinfo publishes the address back.
     *
     * `features.grant-unhandled-scopes` is what hands the client its invitation scope, there being no granting rule
     * for it.
     */
    private fun addressConfig(): Map<String, Any> = invitationsEnabled() and mapOf(
        "features" to mapOf("grant-unhandled-scopes" to true),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to ADDRESS_SCOPES, "default-scopes" to ADDRESS_SCOPES),
            APP_CLIENT_ID to mapOf(
                "public" to false,
                "secret" to APP_CLIENT_SECRET,
                "audience" to "default",
                "allowed-grant-types" to listOf("client_credentials"),
                "allowed-scopes" to listOf("invitations:write"),
                "default-scopes" to emptyList<String>(),
            ),
        ),
        "invitations" to mapOf(
            LOCKED_INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("email" to INVITED),
                "locked-claims" to listOf("email"),
            ),
            UNLOCKED_INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("email" to INVITED),
            ),
        ),
    )

    /**
     * A configured invitation pre-assigning [PROPOSED_NAME] to `given_name`, a claim the flow collects on consent to
     * `profile` and does not require, and the scopes the authorization asks for. Without `profile`, the person
     * consents to no scope the name is collected on, and the invitation neither proposes nor writes it.
     */
    private fun nameConfig(): Map<String, Any> = invitationsEnabled() and mapOf(
        "claims" to mapOf(
            "given_name" to mapOf(
                "enabled" to true,
                "required" to false,
                "type" to "string",
                "template" to "personal",
                "acl" to mapOf(
                    "collected-in-flow" to CONSENTED_TO_PROFILE,
                    "readable-by-person" to CONSENTED_TO_PROFILE,
                    "readable-by-client" to CONSENTED_TO_PROFILE,
                ),
            ),
        ),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to NAME_SCOPES, "default-scopes" to NAME_SCOPES),
        ),
        "invitations" to mapOf(
            NAME_INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("given_name" to PROPOSED_NAME),
            ),
        ),
    )

    private companion object {
        const val LOCKED_INVITATION_ID = "locked-address"
        const val UNLOCKED_INVITATION_ID = "unlocked-address"
        const val NAME_INVITATION_ID = "proposed-name"

        const val APP_CLIENT_ID = "app"
        const val APP_CLIENT_SECRET = "invitation-claim-secret-value"

        /** The invited address, as the invitation spells it, and the same address in another case. */
        const val INVITED = "jane@enterprise.com"
        const val INVITED_SHOUTED = "Jane@Enterprise.com"

        const val OTHER = "other@example.com"

        const val PROPOSED_NAME = "Jane"
        const val SUBMITTED_NAME = "Janet"

        const val CONSENTED_TO_PROFILE = """SCOPE_IS_CONSENTED("profile")"""

        val ADDRESS_SCOPES = listOf("openid", "email")
        val NAME_SCOPES = listOf("openid", "profile")

        @JvmStatic
        fun creatorsAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database -> Creator.entries.map { Arguments.of(database, it) } }

        @JvmStatic
        fun nameAnswersAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database -> NameAnswer.entries.map { Arguments.of(database, it) } }
    }
}
