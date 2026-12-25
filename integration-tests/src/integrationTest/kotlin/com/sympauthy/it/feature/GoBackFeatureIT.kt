package com.sympauthy.it.feature

import com.sympauthy.api.client.api.FlowApi
import com.sympauthy.api.client.model.ConsentInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.it.httpGet
import com.sympauthy.it.internalState
import com.sympauthy.it.location
import com.sympauthy.it.signUpInput
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.net.URI
import java.net.http.HttpResponse

/**
 * Feature scenario — **a person goes back to the page before in a flow, and what they did there is undone on
 * the session.**
 *
 * Under a required `name` the `profile` scope brings onto the claims step, and TOTP enabled and not required:
 *
 * - A person signs up, and the enrollment offered after it carries a `back_url`. Posting it sends them to the
 *   sign-in, which serves its page and offers no way back, and the same address signs up again.
 * - A person signs up, skips the enrollment and reaches the claims step, whose `back_url` sends them to the
 *   enrollment offer again. Posting the same `back_url` a second time, as a double click would, undoes nothing
 *   more: it is answered with the enrollment offer, and the account signed up still holds the session.
 *
 * Under the same `name`, no second factor and a `prompted` audience:
 *
 * - A person signs up and accepts `profile` on the consent page. The `back_url` of the claims step sends them to
 *   the consent page again, which asks for `profile` again: the acceptance was taken back.
 *
 * Source: [sympauthy#822](https://github.com/sympauthy/sympauthy/issues/822) — letting a person go back to the
 * page before in a flow, undoing on the session what that page did; and
 * [sympauthy#906](https://github.com/sympauthy/sympauthy/issues/906) for the consent page.
 */
@Tag("feature")
class GoBackFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "going back from the enrollment offer leads to the sign-in on {0}")
    @EnumSource(Database::class)
    fun goingBackFromTheEnrollmentOfferLeadsToTheSignIn(database: Database) {
        withContainer(database, extraConfig = backConfig(), scopes = PROFILE_SCOPES) { sympauthy, registry ->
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
        withContainer(database, extraConfig = backConfig(), scopes = PROFILE_SCOPES) { sympauthy, registry ->
            withApiClient(sympauthy, state = internalState(authorize(sympauthy, registry))) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                val enrollmentOffer = checkNotNull(flowApi.signUp(signUpInput()).block()?.redirectUrl)
                val skipUrl = checkNotNull(flowApi.getEnrollmentSelection().block()?.skipRedirectUrl)
                val claimsPage = checkNotNull(httpGet(skipUrl).location)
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

                val skippedAgain = httpGet(checkNotNull(offeredAgain.skipRedirectUrl))
                assertEquals(pathOf(claimsPage), skippedAgain.location?.let(::pathOf))
                val completed = flowApi.collectClaims(mutableMapOf("name" to DEFAULT_NAME)).block()?.redirectUrl
                assertEquals(pathOf(registry.redirectUri()), completed?.let(::pathOf))
            }
        }
    }

    @ParameterizedTest(name = "going back from the claims asks for consent again on {0}")
    @EnumSource(Database::class)
    fun goingBackFromTheClaimsAsksForConsentAgain(database: Database) {
        val config = NAME_REQUIRED and FIRST_PARTY_CONSENT_PROMPTED
        withContainer(database, extraConfig = config, scopes = PROFILE_SCOPES) { sympauthy, registry ->
            withApiClient(sympauthy, state = internalState(authorize(sympauthy, registry))) { ctx ->
                val flowApi = ctx.getBean(FlowApi::class.java)
                val consentPage = pageUrl(registry, "consent")
                val signedUp = flowApi.signUp(signUpInput()).block()?.redirectUrl
                assertEquals(pathOf(consentPage), signedUp?.let(::pathOf))
                val asked = checkNotNull(flowApi.getConsent().block()?.scopes)
                assertEquals(listOf("profile"), asked)

                val claimsPage = flowApi.acceptConsent(ConsentInputResource(asked)).block()?.redirectUrl
                assertEquals(pathOf(registry.frontendUrl() + "/collect-claims"), claimsPage?.let(::pathOf))
                val backUrl = checkNotNull(flowApi.getCollectableClaims().block()?.backUrl) {
                    "the claims step after the consent should offer a way back"
                }
                assertEquals(
                    pathOf(consentPage),
                    flowApi.goBack(pageOf(backUrl)).block()?.redirectUrl?.let(::pathOf),
                    "going back should lead to the consent page",
                )
                assertEquals(
                    asked,
                    flowApi.getConsent().block()?.scopes,
                    "the scopes accepted should be asked again once gone back",
                )
            }
        }
    }

    /**
     * The answer to an authorization request asking for [PROFILE_SCOPES]: a redirect to the sign-in, carrying the
     * state.
     */
    private fun authorize(sympauthy: SympauthyContainer, registry: InteractiveFlowRegistry): HttpResponse<String> =
        httpGet(authorizeUrl(sympauthy, registry, mapOf("scope" to PROFILE_SCOPES.joinToString(" "))))

    /** The page [backUrl] names, which the generated client sends as the query parameter it is published under. */
    private fun pageOf(backUrl: String): String = checkNotNull(
        URI.create(backUrl).rawQuery.split("&").firstNotNullOfOrNull {
            it.split("=", limit = 2).takeIf { pair -> pair[0] == "page" }?.get(1)
        }
    ) { "the back_url should name its page: $backUrl" }

    private fun pathOf(url: String): String = URI.create(url).let { "${it.host}:${it.port}${it.path}" }

    /**
     * TOTP enabled and not required, so a sign-up is offered an enrollment it may skip, and a required `name` the
     * client's `profile` scope brings onto the claims step.
     */
    private fun backConfig(): Map<String, Any> = NAME_REQUIRED and mapOf(
        "mfa" to mapOf("required" to false, "totp" to mapOf("enabled" to true)),
    )

    private companion object {
        /** A required `name`, which the client's `profile` scope brings onto the claims step. */
        val NAME_REQUIRED: Map<String, Any> =
            mapOf("claims" to mapOf("name" to mapOf("enabled" to true, "required" to true)))
    }
}
