package com.sympauthy.business.flow.step.linkprovider.manager

import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.VerifiedCredential
import com.sympauthy.business.provider.manager.ProviderClaimsManager
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.config.model.AuthConfig
import com.sympauthy.platform.lock.LockManager
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.UUID

/**
 * What linking a provider identity does is held through the callback, by
 * [com.sympauthy.business.flow.provider.manager.InteractiveFlowSessionOAuth2ProviderManagerTest].
 */
@ExtendWith(MockKExtension::class)
class LinkProviderCredentialApplierTest {

    @MockK
    lateinit var linkProviderManager: InteractiveFlowSessionLinkProviderManager

    @MockK
    lateinit var providerClaimsManager: ProviderClaimsManager

    @MockK
    lateinit var userManager: UserManager

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var collectedClaimManager: CollectedClaimManager

    @MockK
    lateinit var lockManager: LockManager

    @MockK
    lateinit var uncheckedAuthConfig: AuthConfig

    @InjectMockKs
    lateinit var applier: LinkProviderCredentialApplier

    @Test
    fun `apply - Applies no password, declaring nothing and touching nothing`() = runTest {
        // The session is left unable to answer for anything on purpose: a password reaching the link would read
        // the session's account before anything else.
        val session = mockk<OnGoingInteractiveFlowSession>()
        val password = VerifiedCredential.Password(user = mockk(), passwordId = UUID.randomUUID())
        val declaredKinds = mutableListOf<String?>()

        val result = applier.apply(session, password, observedRequestOf()) { declaredKinds += it }

        assertNull(result)
        assertTrue(declaredKinds.isEmpty(), "the dispatch declares what no step applied")
    }
}
