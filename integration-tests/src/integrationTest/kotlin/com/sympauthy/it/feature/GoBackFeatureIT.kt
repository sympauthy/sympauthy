package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.client.FlowCall
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.net.URI

/**
 * Feature scenario — **a person goes back to the page before in a flow, and what they did there is undone on
 * the session.**
 *
 * Under TOTP enabled and not required, and a required `name` the `profile` scope brings onto the claims step:
 *
 * - A person signs up, and the enrollment offered after it carries a `back_url`. Posting it sends them to the
 *   sign-in, which serves its page and offers no way back, and the same address signs up again.
 * - A person signs up, skips the enrollment and reaches the claims step, whose `back_url` sends them to the
 *   enrollment offer again. Posting the same `back_url` a second time, as a double click would, undoes nothing
 *   more: it is answered with the enrollment offer, and the account signed up still holds the session.
 *
 * Source: [sympauthy#822](https://github.com/sympauthy/sympauthy/issues/822) — letting a person go back to the
 * page before in a flow, undoing on the session what that page did.
 */
@Tag("feature")
class GoBackFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "going back from the enrollment offer leads to the sign-in on {0}")
    @EnumSource(Database::class)
    fun goingBackFromTheEnrollmentOfferLeadsToTheSignIn(database: Database) {
        withContainer(database, extraConfig = backConfig(), scopes = SCOPES) { sympauthy, registry ->
            val authorize = authorize(sympauthy, registry)
            withApiClient(sympauthy, state = internalState(authorize)) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                assertNull(
                    flowApi.getSignInConfiguration().block()?.backUrl,
                    "the first step of an authorization offers no way back",
                )

                val enrollmentOffer = checkNotNull(flowApi.signUp(signUpInput()).block()?.redirectUrl)
                val backUrl = checkNotNull(flowApi.getEnrollmentSelection().block()?.backUrl) {
                    "the enrollment offered after a sign-up should offer a way back"
                }

                val signInPage = checkNotNull(flowApi.goBack(pageOf(backUrl)).block()?.redirectUrl)
                assertEquals(pathOf(checkNotNull(authorize.location)), pathOf(signInPage))
                val signIn = checkNotNull(flowApi.getSignInConfiguration().block())
                assertNull(signIn.redirectUrl, "the sign-in should serve its page once gone back to")
                assertNull(signIn.backUrl, "the sign-in gone back to is the first step again")

                val signedUpAgain = flowApi.signUp(signUpInput()).block()?.redirectUrl
                assertEquals(
                    pathOf(enrollmentOffer),
                    signedUpAgain?.let(::pathOf),
                    "the same address should sign up again, and be offered the enrollment",
                )
            }
        }
    }

    @ParameterizedTest(name = "going back from the claims offers the skipped enrollment again, once, on {0}")
    @EnumSource(Database::class)
    fun goingBackFromTheClaimsOffersTheSkippedEnrollmentAgainOnce(database: Database) {
        withContainer(database, extraConfig = backConfig(), scopes = SCOPES) { sympauthy, registry ->
            withApiClient(sympauthy, state = internalState(authorize(sympauthy, registry))) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                val enrollmentOffer = checkNotNull(flowApi.signUp(signUpInput()).block()?.redirectUrl)
                val skipUrl = checkNotNull(flowApi.getEnrollmentSelection().block()?.skipRedirectUrl)
                val claimsPage = checkNotNull(withFlowClient(sympauthy) { it.get(skipUrl) }.location)
                assertEquals(pathOf(registry.frontendUrl() + "/collect-claims"), pathOf(claimsPage))

                val backUrl = checkNotNull(flowApi.getCollectableClaims().block()?.backUrl) {
                    "the claims step after a skipped enrollment should offer a way back"
                }
                val page = pageOf(backUrl)
                assertEquals(
                    pathOf(enrollmentOffer),
                    flowApi.goBack(page).block()?.redirectUrl?.let(::pathOf),
                    "going back should offer the skipped enrollment again",
                )
                assertEquals(
                    pathOf(enrollmentOffer),
                    flowApi.goBack(page).block()?.redirectUrl?.let(::pathOf),
                    "a second back from the claims should undo nothing more",
                )
                val offeredAgain = checkNotNull(flowApi.getEnrollmentSelection().block())
                assertNotNull(offeredAgain.skipRedirectUrl, "the session should still hold the account signed up")

                val skippedAgain = withFlowClient(sympauthy) { it.get(checkNotNull(offeredAgain.skipRedirectUrl)) }
                assertEquals(pathOf(claimsPage), skippedAgain.location?.let(::pathOf))
                val completed = flowApi.collectClaims(mutableMapOf("name" to NAME)).block()?.redirectUrl
                assertEquals(pathOf(registry.redirectUri()), completed?.let(::pathOf))
            }
        }
    }

    /** The answer to an authorization request asking for [SCOPES]: a redirect to the sign-in, carrying the state. */
    private fun authorize(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): FlowCall =
        withFlowClient(sympauthy) { flow ->
            flow.get(authorizeUrl(sympauthy, registry, mapOf("scope" to SCOPES.joinToString(" "))))
        }

    /** The page [backUrl] names, which the generated client sends as the query parameter it is published under. */
    private fun pageOf(backUrl: String): String = checkNotNull(
        URI.create(backUrl).rawQuery.split("&").firstNotNullOfOrNull {
            it.split("=", limit = 2).takeIf { pair -> pair[0] == "page" }?.get(1)
        }
    ) { "the back_url should name its page: $backUrl" }

    private fun pathOf(url: String): String = URI.create(url).let { "${it.host}:${it.port}${it.path}" }

    /**
     * The sign-up [credentials] as the generated resource carries them. It is a map of the identifier claims
     * beside a declared password, and serializes as the map alone, so the password goes in it too.
     */
    private fun signUpInput() = SignUpInputResource(password = credentials().getValue("password"))
        .apply { putAll(credentials()) }

    /**
     * TOTP enabled and not required, so a sign-up is offered an enrollment it may skip, and a required `name` the
     * client's `profile` scope brings onto the claims step.
     */
    private fun backConfig(): Map<String, Any> = mapOf(
        "claims" to mapOf("name" to mapOf("enabled" to true, "required" to true)),
        "mfa" to mapOf("required" to false, "totp" to mapOf("enabled" to true)),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
    )

    private companion object {
        const val NAME = "Ada Lovelace"
        val SCOPES = listOf("openid", "profile")
    }
}
