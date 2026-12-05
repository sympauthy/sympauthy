package com.sympauthy.business.flow.step.mfachallenge.manager

import com.sympauthy.business.flow.mfa.model.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.model.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.model.MfaMethodSelection
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.mfa.manager.TotpManager
import com.sympauthy.business.mfa.model.MfaMethodType
import com.sympauthy.business.user.model.User
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionMfaChallengeManagerTest {

    @MockK
    lateinit var totpManager: TotpManager

    @InjectMockKs
    lateinit var manager: InteractiveFlowSessionMfaChallengeManager

    private val userId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }

    @Test
    fun `getChallengeRoutingResult - single enrolled method - auto-redirects to TOTP challenge`() = runTest {
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns listOf(mockk())

        val result = manager.getChallengeRoutingResult(user)

        assertEquals(MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpChallenge), result)
    }

    @Test
    fun `getChallengeRoutingResult - several enrolled methods - offers a choice without skip`() = runTest {
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns listOf(mockk(), mockk())

        val result = manager.getChallengeRoutingResult(user)

        assertEquals(
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpChallenge)
                ),
                skippable = false
            ),
            result
        )
    }

    @Test
    fun `isChoiceOffered - Offered where the account enrolled several methods`() = runTest {
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns listOf(mockk(), mockk())

        assertTrue(manager.isChoiceOffered(userId))
    }

    @Test
    fun `isChoiceOffered - Not offered where the account enrolled a single method`() = runTest {
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns listOf(mockk())

        assertFalse(manager.isChoiceOffered(userId))
    }

    @Test
    fun `isChoiceOffered - Not offered where the account enrolled none`() = runTest {
        coEvery { totpManager.findConfirmedEnrollments(userId) } returns emptyList()

        assertFalse(manager.isChoiceOffered(userId))
    }
}
