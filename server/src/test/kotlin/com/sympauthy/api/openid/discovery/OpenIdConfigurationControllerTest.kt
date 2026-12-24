package com.sympauthy.api.openid.discovery

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.authorization.ResponseType
import com.sympauthy.business.claim.ClaimAcl
import com.sympauthy.business.claim.ClaimAclExpression
import com.sympauthy.business.claim.ClaimDataType
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.ClaimPublicationPlace
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.business.claim.OpenIdConnectClaimId
import com.sympauthy.business.claim.PersonalClaim
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.jwt.JwtAlgorithm
import com.sympauthy.business.scope.ScopeManager
import com.sympauthy.config.advanced.EnabledAdvancedConfig
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.AuthorizationCodeConfig
import com.sympauthy.config.auth.ByPasswordConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.config.auth.GrantConfig
import com.sympauthy.config.auth.InteractiveFlowConfig
import com.sympauthy.config.auth.TokenConfig
import com.sympauthy.config.urls.EnabledUrlsConfig
import com.sympauthy.config.urls.UrlsConfig
import com.sympauthy.platform.wireName
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI

/**
 * Holds the discovery document to what this server implements.
 *
 * The document is the machine-readable contract a conforming client configures itself from. A
 * capability advertised and not served lands its failure on a correct client doing exactly what it
 * was told; one served and not advertised cannot be found by a client that reads capabilities rather
 * than documentation. Neither has a symptom of its own — the document renders, the endpoints work,
 * and nothing compares the two.
 *
 * Each advertised set is held in both directions. The literal is what is true today, so a set that
 * grows fails here before it reaches a client, which is where the question *does the server actually
 * do this?* gets asked. The comparison against the enum is the other direction, and catches a
 * document hand-written again even where the literal was updated to agree with it.
 *
 * The client authentication methods, the response mode and the subject type have only the literal,
 * because nothing dispatches on a closed set of any of them — an enum there would have this document
 * as its one reader, which relocates the literal rather than deriving it. Naming them here is the only
 * guard they can have.
 */
@ExtendWith(MockKExtension::class)
class OpenIdConfigurationControllerTest {

    @MockK
    lateinit var scopeManager: ScopeManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var uncheckedAdvancedConfig: EnabledAdvancedConfig

    private val uncheckedAuthConfig: AuthConfig = EnabledAuthConfig(
        issuer = "https://issuer.example.com",
        token = TokenConfig(
            accessExpiration = java.time.Duration.ofHours(1),
            idExpiration = java.time.Duration.ofHours(1),
            refreshEnabled = true,
            refreshExpiration = java.time.Duration.ofDays(30),
            dpopRequired = false
        ),
        authorizationCode = AuthorizationCodeConfig(
            expiration = java.time.Duration.ofMinutes(30)
        ),
        interactiveFlow = InteractiveFlowConfig(expiration = java.time.Duration.ofMinutes(30)),
        grant = GrantConfig(expiration = null),
        identifierClaims = emptyList(),
        userMergingEnabled = false,
        byPassword = ByPasswordConfig(enabled = false, passwordRules = emptyList())
    )

    private val uncheckedUrlsConfig: UrlsConfig = EnabledUrlsConfig(
        root = URI.create("https://auth.example.com")
    )

    @InjectMockKs
    lateinit var controller: OpenIdConfigurationController

    @Test
    fun `getConfiguration - Advertise the response types the authorization endpoint implements`() = runTest {
        val configuration = configuration()

        assertEquals(listOf("code"), configuration.responseTypesSupported)
        assertEquals(ResponseType.entries.map { it.wireName }, configuration.responseTypesSupported)
    }

    @Test
    fun `getConfiguration - Advertise the grant types the token endpoint dispatches on`() = runTest {
        val configuration = configuration()

        assertEquals(
            listOf(
                "authorization_code",
                "refresh_token",
                "client_credentials",
                "urn:ietf:params:oauth:grant-type:token-exchange"
            ),
            configuration.grantTypesSupported
        )
        assertEquals(GrantType.entries.map { it.wireName }, configuration.grantTypesSupported)
    }

    @Test
    fun `getConfiguration - Advertise the code challenge methods PKCE verifies`() = runTest {
        val configuration = configuration()

        assertEquals(listOf("S256"), configuration.codeChallengeMethodsSupported)
        assertEquals(CodeChallengeMethod.entries.map { it.value }, configuration.codeChallengeMethodsSupported)
    }

    @Test
    fun `getConfiguration - Advertise the prompt values the authorization endpoint serves`() = runTest {
        val configuration = configuration()

        assertEquals(
            listOf("none", "login", "select_account", "consent", "create"),
            configuration.promptValuesSupported
        )
    }

    @Test
    fun `getConfiguration - Advertise the one response mode the authorization endpoint answers with`() = runTest {
        assertEquals(listOf("query"), configuration().responseModesSupported)
    }

    @Test
    fun `getConfiguration - Advertise that a client may send no request object`() = runTest {
        val configuration = configuration()

        assertEquals(false, configuration.requestParameterSupported)
        assertEquals(false, configuration.requestUriParameterSupported)
        assertEquals(false, configuration.requireRequestUriRegistration)
    }

    @Test
    fun `getConfiguration - Advertise the logout endpoint and back-channel logout naming sid, not front-channel`() =
        runTest {
            val configuration = configuration()

            assertEquals("https://auth.example.com/api/openid/logout", configuration.endSessionEndpoint)
            assertEquals(true, configuration.backchannelLogoutSupported)
            assertEquals(true, configuration.backchannelLogoutSessionSupported)
            assertEquals(false, configuration.frontchannelLogoutSupported)
        }

    @Test
    fun `getConfiguration - Advertise the one claim type this server returns`() = runTest {
        assertEquals(listOf("normal"), configuration().claimTypesSupported)
    }

    @Test
    fun `getConfiguration - Advertise the client authentication methods the token endpoint accepts`() = runTest {
        assertEquals(
            listOf("client_secret_basic", "client_secret_post", "none"),
            configuration().tokenEndpointAuthMethodsSupported
        )
    }

    @Test
    fun `getConfiguration - Advertise the client authentication methods the revocation endpoint accepts`() =
        runTest {
            assertEquals(
                listOf("client_secret_basic", "client_secret_post", "none"),
                configuration().revocationEndpointAuthMethodsSupported
            )
        }

    @Test
    fun `getConfiguration - Advertise the client authentication methods the introspection endpoint accepts`() =
        runTest {
            assertEquals(
                listOf("client_secret_basic", "client_secret_post"),
                configuration().introspectionEndpointAuthMethodsSupported
            )
        }

    @Test
    fun `getConfiguration - Advertise the one subject type this server issues`() = runTest {
        assertEquals(listOf("public"), configuration().subjectTypesSupported)
    }

    @Test
    fun `getConfiguration - Advertise that a client may send the claims parameter`() = runTest {
        assertEquals(true, configuration().claimsParameterSupported)
    }

    @Test
    fun `getConfiguration - Advertise a claim whose file names the discovery document`() = runTest {
        val configuration = configurationWithClaims(
            claim(OpenIdConnectClaimId.EMAIL, verifiedId = OpenIdConnectClaimId.EMAIL_VERIFIED)
        )

        assertEquals(
            listOf(OpenIdConnectClaimId.EMAIL, OpenIdConnectClaimId.EMAIL_VERIFIED),
            configuration.claimsSupported
        )
    }

    @Test
    fun `getConfiguration - Advertise a claim of the deployment's own that names the document`() = runTest {
        val configuration = configurationWithClaims(claim("loyalty_tier"))

        assertEquals(listOf("loyalty_tier"), configuration.claimsSupported)
    }

    @Test
    fun `getConfiguration - Advertise no claim the deployment carries and does not advertise`() = runTest {
        val configuration = configurationWithClaims(
            claim(OpenIdConnectClaimId.NAME),
            claim(OpenIdConnectClaimId.EMAIL, publishedIn = setOf(ClaimPublicationPlace.ID_TOKEN))
        )

        assertEquals(listOf(OpenIdConnectClaimId.NAME), configuration.claimsSupported)
    }

    private suspend fun configurationWithClaims(vararg claims: EnabledClaim): OpenIdConfigurationResource {
        coEvery { scopeManager.listEnabledScopes() } returns emptyList()
        every { claimManager.listEnabledClaims() } returns claims.toList()
        every { uncheckedAdvancedConfig.publicJwtAlgorithm } returns JwtAlgorithm.ES256
        return controller.getConfiguration()
    }

    private fun claim(
        id: String,
        verifiedId: String? = null,
        publishedIn: Set<ClaimPublicationPlace> = ClaimPublicationPlace.entries.toSet()
    ) = PersonalClaim(
        id = id,
        verifiedId = verifiedId,
        dataType = ClaimDataType.STRING,
        group = null,
        required = false,
        allowedValues = null,
        publishedIn = publishedIn,
        publishedInWhenRequested = emptySet(),
        acl = ClaimAcl(
            collectedInFlow = null,
            readableByPerson = ClaimAclExpression("true"),
            writableByPerson = null,
            readableByClient = ClaimAclExpression("true"),
            writableByClient = null
        )
    )

    /**
     * The document built from a deployment serving no scope and no claim, which is every value this
     * class asserts on: none of them is derived from either.
     */
    private suspend fun configuration(): OpenIdConfigurationResource {
        coEvery { scopeManager.listEnabledScopes() } returns emptyList()
        every { claimManager.listEnabledClaims() } returns emptyList()
        every { uncheckedAdvancedConfig.publicJwtAlgorithm } returns JwtAlgorithm.ES256
        return controller.getConfiguration()
    }
}
