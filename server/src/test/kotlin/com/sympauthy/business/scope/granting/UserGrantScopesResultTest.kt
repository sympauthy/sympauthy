package com.sympauthy.business.scope.granting

import com.sympauthy.business.scope.EnabledScope
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class UserGrantScopesResultTest {

    @Test
    fun `grantedScopes - List every scope granted by the results of different methods`() {
        val grantedScope1 = mockk<EnabledScope>()
        val grantedScope2 = mockk<EnabledScope>()
        val grantedScope3 = mockk<EnabledScope>()

        val result1 = ScopeGrantingMethodResult(
            grantedScopes = listOf(grantedScope1),
        )
        val result2 = ScopeGrantingMethodResult(
            grantedScopes = listOf(grantedScope2, grantedScope3),
        )
        val result3 = ScopeGrantingMethodResult()

        val result = UserGrantScopesResult(
            requestedScopes = emptyList(),
            results = listOf(result1, result2, result3)
        )
        assertEquals(listOf(grantedScope1, grantedScope2, grantedScope3), result.grantedScopes)
    }

    @Test
    fun `declinedScopes - List every scope declined by the results of different methods`() {
        val declinedScope1 = mockk<EnabledScope>()
        val declinedScope2 = mockk<EnabledScope>()
        val declinedScope3 = mockk<EnabledScope>()

        val result1 = ScopeGrantingMethodResult(
            declinedScopes = listOf(declinedScope1),
        )
        val result2 = ScopeGrantingMethodResult(
            declinedScopes = listOf(declinedScope2, declinedScope3),
        )
        val result3 = ScopeGrantingMethodResult()

        val result = UserGrantScopesResult(
            requestedScopes = emptyList(),
            results = listOf(result1, result2, result3)
        )
        assertEquals(listOf(declinedScope1, declinedScope2, declinedScope3), result.declinedScopes)
    }
}
