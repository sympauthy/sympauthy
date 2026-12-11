package com.sympauthy.it.feature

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
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.fail
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **a client pre-assigns and locks an identifier claim in the invitations it creates, and the
 * person redeeming any invitation may change an identifier it leaves unlocked.**
 *
 * A client holding `invitations:write` creates an invitation pre-assigning `email` and locking it. Redeemed, the
 * sign-up step answers the address locked, refuses another under `flow.claims.locked`, and signs the person up
 * under the invited address with the field left out.
 *
 * The same client creates one pre-assigning `email` without locking it. Redeemed, the sign-up step suggests the
 * address unlocked; a sign-up submitting another address ends on an account holding that one, and a sign-up
 * leaving the address out is refused under `flow.password.sign_up.missing_claim`. An invitation the configuration
 * declares with an unlocked address is proposed the same way, whoever created it.
 *
 * The sequence is what takes the whole instance: the client API creates the invitation, the authorization binds
 * it, and the sign-up step proposes or holds the value the account is then read back with.
 *
 * Issue: [#838](https://github.com/sympauthy/sympauthy/issues/838), and `docs/design/claims.md`.
 */
@Tag("feature")
class InvitationIdentifierClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "an address a client locks is held to, and the account holds it on {0}")
    @EnumSource(Database::class)
    fun signsUpUnderTheAddressAClientLocks(database: Database) {
        withContainer(database, extraConfig = config(), scopes = SCOPES) { sympauthy, registry ->
            val created = createClientInvitation(sympauthy, lockedClaims = listOf("email"))
            assertEquals(listOf("email"), created.lockedClaims, "the invitation should lock the address")

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, created.token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val email = emailOnTheSignUpStep(flowApi)
                assertEquals(true, email.locked, "the sign-up step should answer the address locked")
                assertEquals(INVITED, email.value, "the sign-up step should answer the invited address")
                assertNull(email.suggestedValue, "a locked address is no suggestion")

                val refusal = assertThrows<HttpClientResponseException>("another address must be refused") {
                    flowApi.signUp(signUpInput(OTHER)).block()
                }
                assertError(refusal, 400, "flow.claims.invalid", "another address is refused on the step")

                assertNotNull(flowApi.signUp(signUpInput(email = null)).block()?.redirectUrl)
            }

            assertEquals(INVITED, signInThenReadEmail(sympauthy, registry, INVITED))
        }
    }

    @ParameterizedTest(name = "an address a client leaves unlocked is suggested, and the submitted one kept on {0}")
    @EnumSource(Database::class)
    fun keepsTheAddressSubmittedOverOneAClientProposes(database: Database) {
        withContainer(database, extraConfig = config(), scopes = SCOPES) { sympauthy, registry ->
            val created = createClientInvitation(sympauthy, lockedClaims = null)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, created.token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val email = emailOnTheSignUpStep(flowApi)
                assertEquals(false, email.locked, "the sign-up step should answer the address unlocked")
                assertEquals(INVITED, email.suggestedValue, "the sign-up step should suggest the invited address")

                assertNotNull(flowApi.signUp(signUpInput(OTHER)).block()?.redirectUrl)
            }

            assertEquals(OTHER, signInThenReadEmail(sympauthy, registry, OTHER))
        }
    }

    @ParameterizedTest(name = "an address a client proposes and the person leaves out is refused on {0}")
    @EnumSource(Database::class)
    fun refusesASignUpLeavingTheProposedAddressOut(database: Database) {
        withContainer(database, extraConfig = config(), scopes = SCOPES) { sympauthy, registry ->
            val created = createClientInvitation(sympauthy, lockedClaims = null)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, created.token)) { ctx ->
                val refusal = assertThrows<HttpClientResponseException>("a missing address must be refused") {
                    ctx.getBean(FlowApi::class.java).signUp(signUpInput(email = null)).block()
                }
                assertError(refusal, 400, "flow.password.sign_up.missing_claim", "the address is still required")
            }
        }
    }

    @ParameterizedTest(name = "an address the configuration proposes is suggested, and the submitted one kept on {0}")
    @EnumSource(Database::class)
    fun keepsTheAddressSubmittedOverOneTheConfigurationProposes(database: Database) {
        withContainer(database, extraConfig = config(), scopes = SCOPES) { sympauthy, registry ->
            val token = sympauthy.getBootstrapInvitationToken(INVITATION_ID)

            withApiClient(sympauthy, state = authorizeWithInvitation(sympauthy, registry, token)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val email = emailOnTheSignUpStep(flowApi)
                assertEquals(false, email.locked, "the sign-up step should answer the address unlocked")
                assertEquals(INVITED, email.suggestedValue, "the sign-up step should suggest the invited address")

                assertNotNull(flowApi.signUp(signUpInput(OTHER)).block()?.redirectUrl)
            }

            assertEquals(OTHER, signInThenReadEmail(sympauthy, registry, OTHER))
        }
    }

    /** The invitation [APP_CLIENT_ID] creates through the client API, pre-assigning [INVITED] to `email`. */
    private fun createClientInvitation(sympauthy: SympauthyContainer, lockedClaims: List<String>?) =
        withApiClient(
            sympauthy,
            token = clientCredentialsToken(sympauthy, APP_CLIENT_ID, APP_CLIENT_SECRET, "invitations:write"),
        ) { ctx ->
            ctx.getBean(ClientApi::class.java).createInvitation1(
                ClientCreateInvitationInputResource(
                    claims = mutableMapOf("email" to INVITED),
                    lockedClaims = lockedClaims?.toMutableList(),
                )
            ).block()?.body()
        } ?: fail("the client should create the invitation")

    /** The state an authorization request redeeming the invitation [token] is answered with. */
    private fun authorizeWithInvitation(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        token: String,
    ): String = withFlowClient(sympauthy) { flow ->
        internalState(flow.get(authorizeUrl(sympauthy, registry, mapOf("invitation_token" to token))))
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

    /** The address `/userinfo` answers once [email] signs in again through [registry]'s flow. */
    private fun signInThenReadEmail(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        email: String,
    ): String? {
        val signedIn = registry.newFlow().withSignInHandler { Credentials.of(email, DEFAULT_PASSWORD) }.run()
        val tokens = exchange(sympauthy, registry, signedIn)
        return withApiClient(sympauthy, token = tokens.accessToken) { ctx ->
            ctx.getBean(OpenidApi::class.java).getUserInfo().block()
        }?.get("email") as? String
    }

    /**
     * A confidential client of the default audience holding `invitations:write`, an invitation the configuration
     * declares pre-assigning [INVITED] to `email` without locking it, and the `email` scope for the flow's client,
     * so that userinfo publishes the address back.
     *
     * `features.grant-unhandled-scopes` is what hands the client its invitation scope, there being no granting
     * rule for it. The `admin` keys are the ones the base configuration leaves out: a bootstrap invitation is
     * created only on a configuration reporting no error, and the server refuses to read the section as absent.
     * The `default` audience enables invitations, which an audience leaves off unless told to.
     */
    private fun config(): Map<String, Any> = mapOf(
        "admin" to mapOf("enabled" to false, "integrated-ui" to false, "audience" to "default"),
        "audiences" to mapOf("default" to mapOf("invitation-enabled" to true)),
        "features" to mapOf("grant-unhandled-scopes" to true),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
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
            INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("email" to INVITED),
            ),
        ),
    )

    private companion object {
        const val INVITATION_ID = "jane-doe"
        const val APP_CLIENT_ID = "app"
        const val APP_CLIENT_SECRET = "invitation-identifier-claim-secret-value"

        const val INVITED = "jane@enterprise.com"
        const val OTHER = "other@example.com"

        val SCOPES = listOf("openid", "email")
    }
}
