package com.sympauthy.business.flow.step.consent

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.consent.Consent
import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class ConsentInteractiveFlowStepManagerTest {

    @MockK
    lateinit var consentManager: ConsentManager

    @MockK
    lateinit var consentRepository: InteractiveFlowSessionStepConsentRepository

    var consentMapper = InteractiveFlowSessionStepConsentMapper()

    @InjectMockKs
    lateinit var manager: ConsentInteractiveFlowStepManager

    private val userId = UUID.randomUUID()
    private val automatic = Audience(id = "default", tokenAudience = "default")
    private val prompted = automatic.copy(firstPartyConsent = FirstPartyConsent.PROMPTED)

    private fun client(audience: Audience = automatic, kind: ClientKind = ClientKind.FIRST_PARTY) = Client(
        id = "client",
        secret = null,
        audience = audience,
        kind = kind,
        allowedGrantTypes = emptySet(),
        authorizationFlow = null
    )

    private fun oauth2(consentedScopes: List<String>?, consentPrompted: Boolean = false) =
        InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = UUID.randomUUID(),
            clientId = "client",
            redirectUri = "https://client.example.com/callback",
            requestedScopes = listOf("openid") + consentedScopes.orEmpty(),
            consentPrompted = consentPrompted,
            consentedScopes = consentedScopes
        )

    private fun consentHolding(scopes: List<String>, userConsentedScopes: List<String>) = Consent(
        id = UUID.randomUUID(),
        userId = userId,
        audienceId = "default",
        clientId = null,
        promptedByClientId = "client",
        scopes = scopes,
        userConsentedScopes = userConsentedScopes,
        consentedAt = LocalDateTime.now(),
        updatedAt = LocalDateTime.now(),
        revokedAt = null,
        revokedBy = null,
        revokedById = null
    )

    @Test
    fun `listScopesToAsk - Ask nothing of a first-party client of an automatic audience`() = runTest {
        val scopes = manager.listScopesToAsk(userId, oauth2(listOf("profile")), client())

        assertEquals(emptyList<String>(), scopes)
        coVerify(exactly = 0) { consentManager.findActiveConsentOrNull(any(), any()) }
    }

    @Test
    fun `listScopesToAsk - Ask a third-party client's scopes the end-user did not accept on the page before`() =
        runTest {
            val partner = client(kind = ClientKind.THIRD_PARTY)
            coEvery { consentManager.findActiveConsentOrNull(userId, partner) } returns
                consentHolding(listOf("profile"), listOf("profile"))

            val scopes = manager.listScopesToAsk(userId, oauth2(listOf("profile", "email")), partner)

            assertEquals(listOf("email"), scopes)
        }

    @Test
    fun `listScopesToAsk - Ask again a scope consented automatically, where the audience prompts`() = runTest {
        val own = client(audience = prompted)
        coEvery { consentManager.findActiveConsentOrNull(userId, own) } returns
            consentHolding(listOf("profile", "email"), listOf("email"))

        val scopes = manager.listScopesToAsk(userId, oauth2(listOf("profile", "email")), own)

        assertEquals(listOf("profile"), scopes)
    }

    @Test
    fun `listScopesToAsk - Ask every scope asked for where the request carried prompt=consent`() = runTest {
        val scopes = manager.listScopesToAsk(userId, oauth2(listOf("profile"), consentPrompted = true), client())

        assertEquals(listOf("profile"), scopes)
        coVerify(exactly = 0) { consentManager.findActiveConsentOrNull(any(), any()) }
    }

    @Test
    fun `listScopesToAsk - Ask nothing of a request asking no consentable scope, prompt=consent or not`() =
        runTest {
            val partner = client(kind = ClientKind.THIRD_PARTY)

            assertEquals(emptyList<String>(), manager.listScopesToAsk(userId, oauth2(emptyList()), partner))
            assertEquals(
                emptyList<String>(),
                manager.listScopesToAsk(userId, oauth2(null, consentPrompted = true), partner)
            )
        }
}
