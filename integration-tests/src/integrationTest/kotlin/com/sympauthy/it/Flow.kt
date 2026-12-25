package com.sympauthy.it

import com.sympauthy.api.client.model.SignUpInputResource
import com.sympauthy.it.AbstractSympauthyIT.Companion.DEFAULT_EMAIL
import com.sympauthy.it.AbstractSympauthyIT.Companion.DEFAULT_PASSWORD
import com.sympauthy.testcontainers.flow.AuthorizationResult
import com.sympauthy.testcontainers.flow.ConsentDecision
import com.sympauthy.testcontainers.flow.Credentials
import com.sympauthy.testcontainers.flow.InteractiveFlow
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import java.net.http.HttpResponse

/**
 * The values a password sign-up posts: the email identifier and the password, as the sign-up step takes them. A
 * scenario with nothing to prove about either takes both defaults; one proving something about an address or a
 * password names it.
 */
fun credentials(email: String = DEFAULT_EMAIL, password: String = DEFAULT_PASSWORD): Map<String, String> =
    mapOf("email" to email, "password" to password)

/**
 * The sign-up the generated resource carries: [password], and [email] where it is not null. The resource is a map
 * of the identifier claims beside a declared password, and serializes as the map alone, so the password goes in
 * it too.
 */
fun signUpInput(email: String? = DEFAULT_EMAIL, password: String = DEFAULT_PASSWORD) =
    SignUpInputResource(password = password).apply {
        put("password", password)
        email?.let { put("email", it) }
    }

/** This flow accepting every consent page it reaches, each page's scopes added to [asked] as it is shown. */
fun InteractiveFlow.acceptingConsent(asked: MutableList<String> = mutableListOf()): InteractiveFlow =
    withConsentHandler { page ->
        asked += page.scopes()
        ConsentDecision.ACCEPT
    }

/**
 * Signs the default person up through [registry]'s flow, accepting every consent page and adding its scopes to
 * [asked].
 */
fun signUpAcceptingConsent(registry: InteractiveFlowRegistry, asked: MutableList<String>): AuthorizationResult =
    registry.newFlow()
        .withSignUpHandler { credentials() }
        .acceptingConsent(asked)
        .run()

/**
 * Signs the default person in through [registry]'s flow, on an authorization request carrying each of [params]
 * beside the ones the flow computes, accepting every consent page and adding its scopes to [asked].
 */
fun signInAcceptingConsent(
    registry: InteractiveFlowRegistry,
    asked: MutableList<String>,
    params: Map<String, String> = emptyMap(),
): AuthorizationResult = params.entries
    .fold(registry.newFlow()) { flow, (name, value) -> flow.withAuthorizationParam(name, value) }
    .withSignInHandler { Credentials.of(DEFAULT_EMAIL, DEFAULT_PASSWORD) }
    .acceptingConsent(asked)
    .run()

/** [idToken], or a failure saying the grant it came from should have carried one. */
fun requireIdToken(idToken: String?): String =
    requireNotNull(idToken) { "the openid scope should yield an id_token" }

/**
 * The signed internal state the `303` answering an authorization request carries, which is what the state-secured
 * flow endpoints are driven with.
 */
fun internalState(authorize: HttpResponse<String>): String {
    val redirect = authorize.location ?: error("authorize 303 had no Location")
    return queryParam(redirect, "state") ?: error("authorize redirect did not carry a state: $redirect")
}
