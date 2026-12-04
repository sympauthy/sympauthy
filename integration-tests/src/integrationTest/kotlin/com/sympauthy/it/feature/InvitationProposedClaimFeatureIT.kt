package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **an invitation proposes, rather than writes, a value it pre-assigns without locking to a
 * claim the flow collects on consent, and the account holds what the person submits for it.**
 *
 * The configuration declares an invitation pre-assigning `given_name`, collected on consent to `profile` and
 * not required. Redeemed, the sign-up goes on to the claims step though no required claim is missing, and the
 * step answers `given_name` uncollected with the invitation's value as its suggestion. The person submits
 * another one, and the account is then read back holding the submitted value rather than the invitation's.
 *
 * The sequence is what takes the whole instance: the configuration is validated at startup and written by the
 * bootstrap, the authorization binds the invitation, the sign-up leaves the value unwritten, and the flow's
 * progress holds the claims step until the person answers it.
 *
 * Issue: [#265](https://github.com/sympauthy/sympauthy/issues/265), and `docs/design/claims.md`.
 */
@Tag("feature")
class InvitationProposedClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a proposed name is suggested, and the submitted one is kept on {0}")
    @EnumSource(Database::class)
    fun keepsTheSubmittedValue(database: Database) {
        withContainer(database, extraConfig = invitationProposingGivenName(), scopes = SCOPES) { sympauthy, registry ->
            val state = authorizeWithInvitation(sympauthy, registry)

            withApiClient(sympauthy, state = state) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val signedUp = flowApi.signUp(signUpInput()).block()?.redirectUrl
                assertTrue(
                    signedUp?.startsWith("${registry.frontendUrl()}/collect-claims") == true,
                    "the sign-up should go on to the claims step, was: $signedUp",
                )

                val givenName = checkNotNull(flowApi.getCollectableClaims().block()?.claims)
                    .single { it.id == "given_name" }
                assertEquals(false, givenName.collected, "the invitation should not have written the name")
                assertNull(givenName.value, "the account should hold no name yet")
                assertEquals(PROPOSED, givenName.suggestedValue, "the step should suggest the invitation's name")

                val collected = flowApi.collectClaims(mutableMapOf("given_name" to SUBMITTED)).block()?.redirectUrl
                assertTrue(
                    collected?.startsWith(registry.redirectUri()) == true,
                    "the flow should complete once the name is answered, was: $collected",
                )
            }

            val signedIn = registry.newFlow()
                .withSignInHandler { Credentials.of(EMAIL, DEFAULT_PASSWORD) }
                .run()
            val tokens = exchange(sympauthy, registry, signedIn)
            val stored = withApiClient(sympauthy, token = tokens.accessToken) { ctx ->
                ctx.getBean(OpenidApi::class.java).getUserInfo().block()
            }
            assertEquals(SUBMITTED, stored?.givenName, "the account should hold the name the person submitted")
        }
    }

    /**
     * The state an authorization request redeeming the configured invitation and asking for [SCOPES] is
     * answered with. Without `profile`, the person consents to no scope the name is collected on, and the
     * invitation neither proposes nor writes it.
     */
    private fun authorizeWithInvitation(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): String {
        val token = sympauthy.getBootstrapInvitationToken(INVITATION_ID)
        val params = mapOf("invitation_token" to token, "scope" to SCOPES.joinToString(" "))
        return withFlowClient(sympauthy) { flow ->
            internalState(flow.get(authorizeUrl(sympauthy, registry, params)))
        }
    }

    /** The sign-up the generated resource carries. The resource serializes as its map alone. */
    private fun signUpInput() = SignUpInputResource(password = DEFAULT_PASSWORD).apply {
        put("password", DEFAULT_PASSWORD)
        put("email", EMAIL)
    }

    /**
     * An invitation of the client's audience pre-assigning [PROPOSED] to `given_name`, a claim the flow
     * collects on consent to `profile` and does not require, and the scopes the authorization asks for.
     *
     * The `admin` keys are the ones the base configuration leaves out: a bootstrap invitation is created only
     * on a configuration reporting no error, and the server refuses to read the section as absent.
     */
    private fun invitationProposingGivenName(): Map<String, Any> = mapOf(
        "admin" to mapOf("enabled" to false, "integrated-ui" to false, "audience" to "default"),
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
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
        "invitations" to mapOf(
            INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("given_name" to PROPOSED),
            ),
        ),
    )

    private companion object {
        const val INVITATION_ID = "jane-doe"
        const val EMAIL = "jane@enterprise.com"

        const val PROPOSED = "Jane"
        const val SUBMITTED = "Janet"

        const val CONSENTED_TO_PROFILE = """SCOPE_IS_CONSENTED("profile")"""

        val SCOPES = listOf("openid", "profile")
    }
}
