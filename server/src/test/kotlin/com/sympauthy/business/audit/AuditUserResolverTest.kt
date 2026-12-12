package com.sympauthy.business.audit

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.config.auth.EnabledAuthConfig
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import jakarta.inject.Provider
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class AuditUserResolverTest {

    private val collectedClaimManager = mockk<CollectedClaimManager>()

    private val totpManager = mockk<TotpManager>()

    private val passkeyManager = mockk<PasskeyManager>()

    private val resolver = AuditUserResolver(
        collectedClaimManagerProvider = Provider { collectedClaimManager },
        totpManagerProvider = Provider { totpManager },
        passkeyManagerProvider = Provider { passkeyManager },
        clientManager = mockk(),
        uncheckedAuthConfig = mockk<EnabledAuthConfig> {
            every { identifierClaims } returns listOf("preferred_username", "email")
        }
    )

    private val userId = UUID.randomUUID()

    private fun identifier(userId: UUID, claimId: String, value: String?): CollectedClaim = mockk {
        every { this@mockk.userId } returns userId
        every { claim.id } returns claimId
        every { this@mockk.value } returns value
    }

    @Test
    fun `resolveUser - Name the account by the first identifier claim it holds, in the order configured`() =
        runTest {
            coEvery { collectedClaimManager.findIdentifierByUserId(userId) } returns listOf(
                identifier(userId, "email", "ada@example.com"),
                identifier(userId, "preferred_username", null)
            )
            coEvery { totpManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

            assertEquals(
                AuditUser(uid = userId.toString(), name = "ada@example.com", type = AuditUserType.USER, hasMfa = true),
                resolver.resolveUser(userId, AuditUserType.USER)
            )
        }

    @Test
    fun `resolveUser - Say an account holding a passkey alone has a second factor`() = runTest {
        coEvery { collectedClaimManager.findIdentifierByUserId(userId) } returns emptyList()
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { passkeyManager.isEnrolled(userId) } returns true

        assertEquals(true, resolver.resolveUser(userId, AuditUserType.USER).hasMfa)
    }

    @Test
    fun `resolveUser - Name the account by the identifier as typed, keeping nothing`() = runTest {
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { passkeyManager.isEnrolled(userId) } returns false
        val resolved: ResolvedUsers = mutableMapOf()

        val user = resolver.resolveUser(userId, AuditUserType.USER, typedIdentifier = "Ada", resolved = resolved)

        assertEquals("Ada", user.name)
        assertTrue(resolved.isEmpty())
        coVerify(exactly = 0) { collectedClaimManager.findIdentifierByUserId(any()) }
    }

    @Test
    fun `resolveUser - Read an account once into what was resolved, whichever type it is named as`() = runTest {
        coEvery { collectedClaimManager.findIdentifierByUserId(userId) } returns
            listOf(identifier(userId, "email", "ada@example.com"))
        coEvery { totpManager.findEnrolledMethodTypes(userId) } returns emptyList()
        coEvery { passkeyManager.isEnrolled(userId) } returns false
        val resolved: ResolvedUsers = mutableMapOf()

        val asUser = resolver.resolveUser(userId, AuditUserType.USER, resolved = resolved)
        val asAdmin = resolver.resolveUser(userId, AuditUserType.ADMIN, resolved = resolved)

        assertEquals(asUser.copy(type = AuditUserType.ADMIN), asAdmin)
        coVerify(exactly = 1) { collectedClaimManager.findIdentifierByUserId(userId) }
        coVerify(exactly = 1) { totpManager.findEnrolledMethodTypes(userId) }
    }

    @Test
    fun `resolveUsers - Read many accounts at once as resolveUser reads each`() = runTest {
        val otherId = UUID.randomUUID()
        val knownId = UUID.randomUUID()
        val known = AuditUser(uid = knownId.toString(), name = "known", type = AuditUserType.USER, hasMfa = false)
        val resolved: ResolvedUsers = mutableMapOf(knownId to known)
        coEvery { collectedClaimManager.listIdentifierByUserIds(listOf(userId, otherId)) } returns listOf(
            identifier(userId, "email", "ada@example.com"),
            identifier(userId, "preferred_username", "ada")
        )
        coEvery { totpManager.findEnrolledUserIds(listOf(userId, otherId)) } returns setOf(otherId)
        coEvery { passkeyManager.findEnrolledUserIds(listOf(userId, otherId)) } returns emptySet()

        resolver.resolveUsers(listOf(userId, otherId, knownId, userId), resolved)

        assertEquals(
            mapOf(
                userId to AuditUser(userId.toString(), name = "ada", type = AuditUserType.USER, hasMfa = false),
                otherId to AuditUser(otherId.toString(), name = null, type = AuditUserType.USER, hasMfa = true),
                knownId to known
            ),
            resolved
        )
    }
}
