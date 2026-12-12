package com.sympauthy.business.flow.step.mfachallenge

import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.mfa.AvailableMfaMethod
import com.sympauthy.business.flow.mfa.InteractiveFlowSessionMfaManager
import com.sympauthy.business.flow.mfa.MfaAutoRedirect
import com.sympauthy.business.flow.mfa.MfaMethodSelection
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.user.User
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
class MfaChallengeInteractiveFlowStepManagerTest {

    @MockK
    lateinit var mfaManager: InteractiveFlowSessionMfaManager

    @InjectMockKs
    lateinit var manager: MfaChallengeInteractiveFlowStepManager

    private val userId = UUID.randomUUID()
    private val user = mockk<User> { every { id } returns userId }

    @Test
    fun `getChallengeRoutingResult - single enrolled method - auto-redirects to its challenge`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)

        assertEquals(
            MfaAutoRedirect(InteractiveFlowStepPage.MfaPasskeyChallenge),
            manager.getChallengeRoutingResult(user)
        )
    }

    @Test
    fun `getChallengeRoutingResult - several enrolled methods - offers a choice without skip`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        assertEquals(
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpChallenge),
                    AvailableMfaMethod(type = MfaMethodType.PASSKEY, page = InteractiveFlowStepPage.MfaPasskeyChallenge)
                ),
                skippable = false
            ),
            manager.getChallengeRoutingResult(user)
        )
    }

    @Test
    fun `isChoiceOffered - Offered where the account holds several methods`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)

        assertTrue(manager.isChoiceOffered(userId))
    }

    @Test
    fun `isChoiceOffered - Not offered where the account holds a single method`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)

        assertFalse(manager.isChoiceOffered(userId))
    }

    @Test
    fun `isChoiceOffered - Offered where the account holds none, so that nothing passes a challenge for nothing`() =
        runTest {
            coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns emptyList()

            assertTrue(manager.isChoiceOffered(userId))
        }
}
