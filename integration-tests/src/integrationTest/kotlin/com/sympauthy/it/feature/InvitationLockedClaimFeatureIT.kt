package com.sympauthy.it.feature

import com.nimbusds.jose.util.JSONObjectUtils
import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import io.micronaut.http.client.exceptions.HttpClientResponseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Feature scenario — **an invitation locking a claim value shows it to the person redeeming it, refuses a
 * sign-up under another value, and leaves the account holding the value as the invitation spells it.**
 *
 * The configuration declares an invitation pre-assigning `email` and locking it. Redeemed, the sign-up step
 * answers the address locked with its value; a sign-up submitting another address is refused on the step
 * under `flow.claims.locked`, and one submitting the same address in another case goes through. The account
 * is then reached by the invited address, and publishes it in the invitation's spelling rather than the
 * typed one. Where another account already holds the invited address, the sign-up fails the session under
 * `flow.sign_up.locked_claim_taken` instead, since nothing the person changes on the page gets them past it.
 *
 * The sequence is what takes the whole instance: the configuration is validated at startup and written by the
 * bootstrap, the authorization binds the invitation, and the flow's steps read and enforce the lock.
 *
 * Issue: [#795](https://github.com/sympauthy/sympauthy/issues/795), and `docs/design/claims.md`.
 */
@Tag("feature")
class InvitationLockedClaimFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "a locked address is shown, held to, and kept as the invitation spells it on {0}")
    @EnumSource(Database::class)
    fun signsUpUnderTheLockedValue(database: Database) {
        withContainer(database, extraConfig = invitationLockingEmail(), scopes = SCOPES) { sympauthy, registry ->
            val state = authorizeWithInvitation(sympauthy, registry)

            withApiClient(sympauthy, state = state) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)

                val password = checkNotNull(flowApi.getSignUpConfiguration().block()?.password)
                val email = password.identifierClaims.single { it.id == "email" }
                assertEquals(true, email.locked, "the sign-up step should answer the address locked")
                assertEquals(INVITED, email.value, "the sign-up step should answer the invited address")

                val refusal = assertThrows<HttpClientResponseException>("another address must be refused") {
                    flowApi.signUp(signUpInput(OTHER)).block()
                }
                assertError(refusal, 400, "flow.claims.invalid", "another address is refused on the step")
                assertEquals(
                    mapOf("email" to "flow.claims.locked"), propertyErrorsOf(refusal),
                    "the refusal should name the locked claim",
                )

                val completed = flowApi.signUp(signUpInput(INVITED_SHOUTED)).block()?.redirectUrl
                assertNotNull(completed, "the address in another case should be accepted")
            }

            val signedIn = registry.newFlow()
                .withSignInHandler { Credentials.of(INVITED, DEFAULT_PASSWORD) }
                .run()
            val tokens = exchange(sympauthy, registry, signedIn)
            val stored = withApiClient(sympauthy, token = tokens.accessToken) { ctx ->
                ctx.getBean(OpenidApi::class.java).getUserInfo().block()
            }
            assertEquals(
                INVITED, stored?.get("email"),
                "the account should hold the address as the invitation spells it",
            )
        }
    }

    @ParameterizedTest(name = "a locked address another account holds fails the sign-up on {0}")
    @EnumSource(Database::class)
    fun failsWhereTheLockedValueIsTaken(database: Database) {
        withContainer(database, extraConfig = invitationLockingEmail(), scopes = SCOPES) { sympauthy, registry ->
            signUp(registry, INVITED)
            val state = authorizeWithInvitation(sympauthy, registry)

            withApiClient(sympauthy, state = state) { ctx ->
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

    /** The state an authorization request redeeming the configured invitation is answered with. */
    private fun authorizeWithInvitation(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): String {
        val token = sympauthy.getBootstrapInvitationToken(INVITATION_ID)
        return withFlowClient(sympauthy) { flow ->
            internalState(flow.get(authorizeUrl(sympauthy, registry, mapOf("invitation_token" to token))))
        }
    }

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

    /**
     * An invitation of the client's audience pre-assigning [INVITED] to `email` and locking it, and the `email`
     * scope, so that userinfo publishes the address back. The base configuration allows the client `openid`
     * alone and defaults it to the same, so both lists are overridden with the pair.
     *
     * The `admin` keys are the ones the base configuration leaves out: a bootstrap invitation is created only
     * on a configuration reporting no error, and the server refuses to read the section as absent.
     * The `default` audience enables invitations, which an audience leaves off unless told to.
     */
    private fun invitationLockingEmail(): Map<String, Any> = mapOf(
        "admin" to mapOf("enabled" to false, "integrated-ui" to false, "audience" to "default"),
        "audiences" to mapOf("default" to mapOf("invitation-enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
        "invitations" to mapOf(
            INVITATION_ID to mapOf(
                "audience" to "default",
                "claims" to mapOf("email" to INVITED),
                "locked-claims" to listOf("email"),
            ),
        ),
    )

    private companion object {
        const val INVITATION_ID = "jane-doe"

        /** The invited address, as the invitation spells it, and the same address in another case. */
        const val INVITED = "jane@enterprise.com"
        const val INVITED_SHOUTED = "Jane@Enterprise.com"

        const val OTHER = "other@example.com"

        val SCOPES = listOf("openid", "email")
    }
}
