package com.sympauthy.it.feature

import com.nimbusds.jose.util.JSONObjectUtils
import com.nimbusds.jwt.SignedJWT
import com.sympauthy.api.client.api.OpenidApi
import com.sympauthy.api.client.model.TokenResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource

/**
 * Feature scenario — **an operator decides every place each claim is published in, and which channels a client
 * opens to a claim by asking for it.**
 *
 * `claims.<id>.published-in` names the places, and a claim naming none is published nowhere. The first scenario
 * covers the two OpenID channels: four custom claims sit under the `profile` scope — `loyalty_tier` names both,
 * `preferences` names `userinfo`, `internal_ref` names `id-token` and `internal_note` names nothing — beside two
 * OpenID claims, `name`, which takes both channels from the shipped `personal` template, and `nickname`, which
 * overrides that template with an empty list. One person signs up supplying every one of them, and the single
 * authorization that follows is read twice: the `id_token` it was issued, verified against the server's own key
 * set, and the `/userinfo` it reads with the access token issued beside it.
 *
 * Each channel must carry the claims that name it and the one that names both, and neither may carry the claim
 * that names the other or either claim that names nothing. That last pair is the point of the default: a value no
 * file placed is withheld rather than published, and `nickname` shows it holds for a claim of the specification as
 * much as for a deployment's own. `name` is the other half — the claims OpenID Connect defines reach both channels
 * because the shipped template says so, which is what a deployment that never mentions publication keeps.
 *
 * No unit test reaches this: the places are built by different classes from the same collected rows, and what
 * proves they disagree on purpose is one grant answered by all of them. `/userinfo` carrying a custom claim at all
 * is new here — the response had no property for one — so those assertions read the deserialized wire body, while
 * `name` and `nickname` are read off their declared fields, which is what shows the two living side by side.
 *
 * The second scenario reads the two places a resource server holding a token reaches, off a confidential client's
 * own grant: `stored_tier` names `access-token`, `stored_ref` names `introspection`, and `secret_note` names both
 * while the ACL refuses the client every one of its claims. The decoded access token and the introspection
 * response must each carry the claim that named it and not the other's, the id token issued beside them must carry
 * neither, and none of the three may carry `secret_note` — naming a place is not being allowed to reach it, and
 * the ACL is what decides who may be told. Two components of the address group name `introspection` beside them,
 * because the one object OpenID Connect Core §5.1.1 defines is what every place assembles them into and the
 * response serializes it as a nested member rather than as a claim of its own.
 *
 * `secret_note` is required as well as hidden, so the scenario reaches the token exchange only if the flow reads a
 * person's claims back through the half it collects them through. It takes the whole instance because the three
 * places are answered by two generators and a controller from one authorization, and because introspection is
 * answered to a client that authenticated.
 *
 * `claims.<id>.published-in-when-requested` names the channels a value travels through only for a request that
 * named the claim, and the `claims` parameter of OpenID Connect Core §5.5 is how a client names one. The third
 * scenario turns on six custom claims under the `profile` scope: `loyalty_tier` is published in `userinfo` always
 * and in the id token on request, `shoe_size` is published in the id token always and in `userinfo` on request,
 * `audit_ref` is published nowhere and in the id token on request, `internal_note` opens no channel at all, and
 * `cross_tier` and `cross_ref` are published nowhere and open *both* channels to a request. One person signs up
 * supplying every one of them through an authorization carrying the [ClaimsRequest], and the id token,
 * `/userinfo`, and the id token the refresh grant reissues are read.
 *
 * Asked for `loyalty_tier`, `internal_note` and `cross_tier` for the id token and `shoe_size` and `cross_ref` for
 * `userinfo`, the id token must carry `loyalty_tier` because the request asked and the deployment opened that
 * channel, `/userinfo` must carry it too because it is published there always, and `shoe_size` must appear in both
 * for the mirror-image reason. `internal_note` must appear in neither: a request cannot reach a channel nobody
 * opened, and the response is a normal one rather than an error. `audit_ref` must appear nowhere either, because
 * this request did not name it — which is what separates the second list from publishing outright.
 *
 * **`cross_tier` and `cross_ref` are what tell the two members of the parameter apart.** Both open both channels,
 * so nothing in the configuration decides which channel carries which; the request alone does, and it named one in
 * each member. `cross_tier` must therefore reach the id token and not `/userinfo`, and `cross_ref` the other way
 * round. Every other claim here is published always in whichever channel it is not asked for in, so a server that
 * read the parameter as one set of names rather than one per channel would answer all of them correctly and these
 * two wrongly.
 *
 * Asked for nothing, the same deployment answers exactly what `published-in` alone says — every on-request channel
 * stays shut, the two that are open in both directions included. That is what makes the key safe to ship: a
 * deployment that opened a channel is unchanged for every client that does not ask.
 *
 * The refresh is the half no unit test reaches and the one the design turns on: the parameter arrived at
 * `/authorize`, the session that received it is gone, and the id token the refresh mints has to carry the same
 * claims as the one the code exchange did. A request held on the session alone would pass every other assertion
 * here and fail this one.
 *
 * The parameter reaches `/authorize` through `InteractiveFlow.withAuthorizationParam`, so the driver still owns the
 * request — the PKCE pair, the state and the code exchange are its own.
 *
 * Source: [sympauthy#485](https://github.com/sympauthy/sympauthy/issues/485),
 * [sympauthy#493](https://github.com/sympauthy/sympauthy/issues/493),
 * [sympauthy#510](https://github.com/sympauthy/sympauthy/issues/510) and
 * [sympauthy#512](https://github.com/sympauthy/sympauthy/issues/512), and `docs/design/claims.md`.
 */
@Tag("feature")
class ClaimPublicationFeatureIT : AbstractSympauthyIT() {

    /**
     * The `claims` parameter an authorization carries, and what each channel then answers for the claims opened to a
     * request, by claim id. A null value is a claim the channel must not carry.
     */
    enum class ClaimsRequest(
        private val label: String,
        val parameter: String?,
        val idToken: Map<String, String?>,
        val userInfo: Map<String, String?>,
    ) {
        PER_CHANNEL(
            "a request naming claims per channel",
            CLAIMS_PARAMETER,
            idToken = mapOf(
                "loyalty_tier" to GOLD, "shoe_size" to SIZE, "internal_note" to null, "audit_ref" to null,
                "cross_tier" to CROSS_TIER, "cross_ref" to null,
            ),
            userInfo = mapOf(
                "loyalty_tier" to GOLD, "shoe_size" to SIZE, "internal_note" to null, "audit_ref" to null,
                "cross_tier" to null, "cross_ref" to CROSS_REF,
            ),
        ),
        NONE(
            "a request naming none",
            null,
            idToken = mapOf(
                "loyalty_tier" to null, "shoe_size" to SIZE, "internal_note" to null, "audit_ref" to null,
                "cross_tier" to null, "cross_ref" to null,
            ),
            userInfo = mapOf(
                "loyalty_tier" to GOLD, "shoe_size" to null, "internal_note" to null, "audit_ref" to null,
                "cross_tier" to null, "cross_ref" to null,
            ),
        );

        override fun toString(): String = label
    }

    @ParameterizedTest(name = "each channel carries the claims that name it on {0}")
    @EnumSource(Database::class)
    fun eachChannelCarriesTheClaimsThatNameIt(database: Database) {
        withContainer(database, extraConfig = claimsPublishedPerChannel(), scopes = SCOPES) { sympauthy, registry ->
            val tokens = signUpCollectingClaims(sympauthy, registry)

            val idTokenClaims = verifyIdTokenSignature(sympauthy, requireIdToken(tokens.idToken))
            assertEquals(FULL_NAME, idTokenClaims.getStringClaim("name"), "an OpenID claim, from the template")
            assertEquals(GOLD, idTokenClaims.getStringClaim("loyalty_tier"), "a claim naming both channels")
            assertEquals(REFERENCE, idTokenClaims.getStringClaim("internal_ref"), "a claim naming the id token")
            assertNull(idTokenClaims.getClaim("preferences"), "a claim naming /userinfo alone")
            assertNull(idTokenClaims.getClaim("internal_note"), "a claim naming no channel at all")
            assertNull(idTokenClaims.getClaim("nickname"), "an OpenID claim the deployment publishes nowhere")

            val userInfo = readUserInfo(sympauthy, tokens.accessToken)
            assertEquals(FULL_NAME, userInfo["name"], "an OpenID claim naming /userinfo")
            assertEquals(GOLD, userInfo["loyalty_tier"], "a claim naming both channels")
            assertEquals(DARK, userInfo["preferences"], "a claim naming /userinfo")
            assertNull(userInfo["internal_ref"], "a claim naming the id token alone")
            assertNull(userInfo["internal_note"], "a claim naming no channel at all")
            assertNull(userInfo["nickname"], "an OpenID claim the deployment publishes nowhere")
        }
    }

    @ParameterizedTest(name = "a token and its introspection each carry the claims that name them on {0}")
    @EnumSource(Database::class)
    fun tokenAndItsIntrospectionEachCarryTheClaimsThatNameThem(database: Database) {
        withContainer(
            database,
            extraConfig = claimsPublishedPerTokenPlace(),
            client = Client.confidentialClient(clientId, CLIENT_SECRET),
            scopes = TOKEN_PLACE_SCOPES,
        ) { sympauthy, registry ->
            val tokens = signUpCollectingClaims(sympauthy, registry)
            val accessToken = tokens.accessToken

            val accessTokenClaims = SignedJWT.parse(accessToken).jwtClaimsSet
            assertEquals(GOLD, accessTokenClaims.getStringClaim("stored_tier"), "a claim naming the access token")
            assertNull(accessTokenClaims.getClaim("stored_ref"), "a claim naming introspection alone")
            assertNull(accessTokenClaims.getClaim("secret_note"), "a claim the ACL refuses the client")

            val idTokenClaims = verifyIdTokenSignature(sympauthy, requireIdToken(tokens.idToken))
            assertNull(idTokenClaims.getClaim("stored_tier"), "a claim naming the access token alone")
            assertNull(idTokenClaims.getClaim("stored_ref"), "a claim naming introspection alone")

            val introspection = introspectedMembers(sympauthy, registry, accessToken)

            assertEquals(true, introspection["active"])
            assertEquals(REFERENCE, introspection["stored_ref"], "a claim naming introspection")
            assertNull(introspection["stored_tier"], "a claim naming the access token alone")
            assertNull(introspection["secret_note"], "a claim the ACL refuses the client")

            @Suppress("UNCHECKED_CAST")
            val address = introspection["address"] as? Map<String, Any>
            requireNotNull(address) { "the claims of the address group should be one object" }
            assertEquals(LOCALITY, address["locality"], "a component of the address object")
            assertEquals("$LOCALITY\n$COUNTRY", address["formatted"], "the rendered address")
        }
    }

    @ParameterizedTest(name = "each channel carries what is published there and what {1} asks for on {0}")
    @MethodSource("claimsRequestsAcrossDatabases")
    fun eachChannelCarriesWhatIsPublishedThereAndWhatARequestAsksFor(database: Database, request: ClaimsRequest) {
        withContainer(
            database,
            extraConfig = claimsOpenedToARequest(),
            client = Client.confidentialClient(clientId, CLIENT_SECRET),
            scopes = REQUEST_SCOPES,
        ) { sympauthy, registry ->
            val tokens = signUpCollectingClaims(sympauthy, registry, request.parameter)

            val idTokenClaims = verifyIdTokenSignature(sympauthy, requireIdToken(tokens.idToken))
            assertCarries("the id token", request.idToken, idTokenClaims::getClaim)
            assertCarries("/userinfo", request.userInfo, readUserInfo(sympauthy, tokens.accessToken)::get)

            val refreshToken = requireNotNull(tokens.refreshToken) { "refresh-enabled should yield a refresh token" }
            val refreshed = refresh(sympauthy, registry, refreshToken)
            val refreshedIdToken = requireNotNull(refreshed.idToken) {
                "the refresh response should carry an id_token, body=$refreshed"
            }
            assertNotEquals(tokens.idToken, refreshedIdToken, "the refresh should issue a new id_token")
            assertCarries(
                "the reissued id token", request.idToken, verifyIdTokenSignature(sympauthy, refreshedIdToken)::getClaim
            )
        }
    }

    /** Asserts [place] carries each claim of [expected] with its value, and none whose value is null. */
    private fun assertCarries(place: String, expected: Map<String, String?>, claim: (String) -> Any?) {
        expected.forEach { (id, value) ->
            val message = if (value == null) "$place should not carry $id" else "$place should carry $id"
            assertEquals(value, claim(id), message)
        }
    }

    /** What `/userinfo` answers to [accessToken]. */
    private fun readUserInfo(sympauthy: SympauthyContainer, accessToken: String): Map<String, Any> =
        requireNotNull(
            withApiClient(sympauthy, token = accessToken) { ctx ->
                ctx.getBean(OpenidApi::class.java).getUserInfo().block()
            }
        ) { "userinfo returned an empty body" }

    /**
     * The members introspecting [token] as [registry]'s client answers, read off the raw body: the generated model
     * holds the members RFC 7662 defines and drops the claims published beside them, which are what this scenario
     * asserts.
     */
    private fun introspectedMembers(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        token: String,
    ): Map<String, Any> {
        val response = httpPostForm(
            checkNotNull(discovery(sympauthy).introspectionEndpoint) {
                "the deployment publishes no introspection endpoint"
            },
            mapOf("token" to token),
            basicAuth(registry),
        )
        assertEquals(200, response.statusCode(), "introspection should answer, body=${response.body()}")
        return JSONObjectUtils.parse(response.body())
    }

    /**
     * Signs a person up supplying [COLLECTED] for every claim the flow asks for, through an authorization carrying
     * [claimsParameter] as its `claims` parameter, and exchanges the code it yields. A null [claimsParameter] sends
     * no such parameter at all.
     */
    private fun signUpCollectingClaims(
        sympauthy: SympauthyContainer,
        registry: InteractiveFlowRegistry,
        claimsParameter: String? = null,
    ): TokenResource {
        val signedUp = registry.newFlow()
            .apply { claimsParameter?.let { withAuthorizationParam("claims", it) } }
            .withSignUpHandler { credentials(EMAIL) }
            .withClaimsHandler { requested -> requested.associate { it.id() to COLLECTED.getValue(it.id()) } }
            .run()
        return exchange(sympauthy, registry, signedUp)
    }

    /**
     * The four custom claims the first scenario turns on, under the `profile` scope the person consents to, and the
     * client allowed and defaulted to that scope — the base configuration allows `openid` alone, and a flow asking
     * for more than its client allows is refused before any step runs.
     *
     * `name` is turned on and otherwise left alone: it keeps the `personal` template, the `profile` consent scope
     * and the channels the shipped file gives it, which is the point of asserting it.
     */
    private fun claimsPublishedPerChannel(): Map<String, Any> = mapOf(
        "claims" to mapOf(
            "name" to mapOf("enabled" to true, "required" to true),
            // Enabled and published nowhere: an OpenID claim the deployment withholds from both channels,
            // which the sign-up still collects and neither channel may carry.
            "nickname" to mapOf("enabled" to true, "published-in" to emptyList<String>()),
            "loyalty_tier" to customClaim(publishedIn = listOf("id-token", "userinfo")),
            "preferences" to customClaim(publishedIn = listOf("userinfo")),
            "internal_ref" to customClaim(publishedIn = listOf("id-token")),
            "internal_note" to customClaim(),
        ),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to SCOPES, "default-scopes" to SCOPES),
        ),
    )

    /**
     * The three custom claims the second scenario turns on: one in the access token, one in the introspection
     * response, and one naming both that the ACL refuses the client. `secret_note` is still required, collected in
     * the flow and readable by the person, so the sign-up supplies a value for it and what keeps it out of both
     * places is the client's half of the ACL alone.
     */
    private fun claimsPublishedPerTokenPlace(): Map<String, Any> = mapOf(
        "claims" to mapOf(
            "stored_tier" to customClaim(publishedIn = listOf("access-token")),
            "stored_ref" to customClaim(publishedIn = listOf("introspection")),
            // Two components of the address group, which every place assembles into the one object
            // OpenID Connect Core §5.1.1 defines rather than publishing as members of their own.
            "locality" to addressClaim(),
            "country" to addressClaim(),
            "secret_note" to customClaim(
                publishedIn = listOf("access-token", "introspection"),
                readableByClient = false,
            ),
        ),
        "clients" to mapOf(
            clientId to mapOf(
                "allowed-scopes" to TOKEN_PLACE_SCOPES,
                "default-scopes" to TOKEN_PLACE_SCOPES,
            ),
        ),
    )

    /**
     * The six custom claims the third scenario turns on, under the `profile` scope the person consents to, the
     * client allowed and defaulted to that scope and `offline_access`, and the refresh grant it is refreshed through.
     */
    private fun claimsOpenedToARequest(): Map<String, Any> = mapOf(
        "auth" to mapOf("token" to mapOf("refresh-enabled" to true)),
        "claims" to mapOf(
            "loyalty_tier" to customClaim(
                publishedIn = listOf("userinfo"),
                publishedInWhenRequested = listOf("id-token"),
            ),
            "shoe_size" to customClaim(
                publishedIn = listOf("id-token"),
                publishedInWhenRequested = listOf("userinfo"),
            ),
            // Carried nowhere until a request names it, which no request here does: it is what separates a
            // channel opened to a request from one published in outright.
            "audit_ref" to customClaim(publishedInWhenRequested = listOf("id-token")),
            "internal_note" to customClaim(),
            // Both channels open to a request and neither published in, so the one the request names is the
            // only one that may carry the value. They are the pair that tells the two members of the parameter
            // apart: a request read as one set would put each of them in both channels.
            "cross_tier" to customClaim(publishedInWhenRequested = listOf("id-token", "userinfo")),
            "cross_ref" to customClaim(publishedInWhenRequested = listOf("id-token", "userinfo")),
        ),
        "clients" to mapOf(
            clientId to mapOf("allowed-scopes" to REQUEST_SCOPES, "default-scopes" to REQUEST_SCOPES),
        ),
    )

    private fun customClaim(
        publishedIn: List<String> = emptyList(),
        publishedInWhenRequested: List<String> = emptyList(),
        readableByClient: Boolean = true,
    ): Map<String, Any> = mapOf(
        "enabled" to true,
        "required" to true,
        "type" to "string",
        // The `personal` template, because the flow collects the value: it is what says the claim belongs
        // to the person. It opens no door, so the claim opens the three these scenarios need.
        "template" to "personal",
        // Always written, so each claim is published in exactly the places a scenario names: the template
        // offers the two OpenID channels and the document, and an empty list withholds all three.
        "published-in" to publishedIn,
        "published-in-when-requested" to publishedInWhenRequested,
        "acl" to mapOf(
            "collected-in-flow" to CONSENTED_TO_PROFILE,
            "readable-by-person" to CONSENTED_TO_PROFILE,
            "readable-by-client" to if (readableByClient) CONSENTED_TO_PROFILE else "false",
        ),
    )

    /**
     * A component of the address group, turned on and published in the introspection response, keeping the
     * `personal` template's consent scope and group.
     */
    private fun addressClaim(): Map<String, Any> = mapOf(
        "enabled" to true,
        "published-in" to listOf("introspection"),
    )

    private companion object {

        const val CONSENTED_TO_PROFILE = """SCOPE_IS_CONSENTED("profile")"""
        const val EMAIL = "published-in@example.com"
        const val CLIENT_SECRET = "claim-publication-client-secret-value"
        const val FULL_NAME = "Ada Lovelace"
        const val GOLD = "gold"
        const val DARK = "dark"
        const val SIZE = "43"
        const val REFERENCE = "CRM-4417"
        const val NOTE = "renewal due"
        const val NICKNAME = "Ada"
        const val LOCALITY = "Brussels"
        const val COUNTRY = "Belgium"
        const val CROSS_TIER = "platinum"
        const val CROSS_REF = "CRM-7781"

        val SCOPES = listOf("openid", "profile")

        /** The second scenario consents to `address` as well, for the claims of that group. */
        val TOKEN_PLACE_SCOPES = SCOPES + "address"

        /** The third scenario asks for `offline_access` as well, for the refresh token it is refreshed with. */
        val REQUEST_SCOPES = listOf("openid", "offline_access", "profile")

        /**
         * Three claims for the id token and two for `/userinfo`, as §5.5 spells the parameter. The `essential`
         * member against `internal_note` is read past, which is the one assertion that would change if the flag
         * ever came to mean something.
         */
        const val CLAIMS_PARAMETER = """{"id_token":{"loyalty_tier":null,"internal_note":{"essential":true},""" +
            """"cross_tier":null},"userinfo":{"shoe_size":null,"cross_ref":null}}"""

        /** The value the sign-up collects for each claim its flow asks for, by claim id. */
        val COLLECTED: Map<String, String> = mapOf(
            "email" to EMAIL,
            "name" to FULL_NAME,
            "nickname" to NICKNAME,
            "loyalty_tier" to GOLD,
            "preferences" to DARK,
            "internal_ref" to REFERENCE,
            "internal_note" to NOTE,
            "stored_tier" to GOLD,
            "stored_ref" to REFERENCE,
            "secret_note" to NOTE,
            "locality" to LOCALITY,
            "country" to COUNTRY,
            "shoe_size" to SIZE,
            "audit_ref" to REFERENCE,
            "cross_tier" to CROSS_TIER,
            "cross_ref" to CROSS_REF,
        )

        @JvmStatic
        fun claimsRequestsAcrossDatabases(): List<Arguments> =
            Database.entries.flatMap { database -> ClaimsRequest.entries.map { Arguments.of(database, it) } }
    }
}
