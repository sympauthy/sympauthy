package com.sympauthy.business.flow.step.linkprovider

import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.claim.ClaimManager
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.VerifiedCredential
import com.sympauthy.business.provider.ProviderClaimsManager
import com.sympauthy.business.securitycontext.edge.observedRequestOf
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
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
 * [com.sympauthy.business.flow.provider.InteractiveFlowSessionOAuth2ProviderManagerTest].
 */
@ExtendWith(MockKExtension::class)
class LinkProviderCredentialApplierTest {

    @MockK
    lateinit var linkProviderManager: LinkProviderInteractiveFlowStepManager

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

    @MockK(relaxed = true)
    lateinit var auditManager: AuditManager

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
