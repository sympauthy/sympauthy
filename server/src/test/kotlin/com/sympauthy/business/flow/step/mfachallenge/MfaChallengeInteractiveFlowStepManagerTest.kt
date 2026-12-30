package com.sympauthy.business.flow.step.mfachallenge

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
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
import org.junit.jupiter.api.assertThrows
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
    private val session = mockk<OnGoingInteractiveFlowSession>()

    private fun sessionOfUser() {
        every { session.userId } returns userId
    }

    private fun browserCanUsePasskey(usable: Boolean) {
        every { session.passkeyUsable } returns usable
    }

    @Test
    fun `getChallengeRoutingResult - Auto-redirect a single enrolled method to its challenge`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)
        browserCanUsePasskey(true)

        assertEquals(
            MfaAutoRedirect(InteractiveFlowStepPage.MfaPasskeyChallenge),
            manager.getChallengeRoutingResult(session, user)
        )
    }

    @Test
    fun `getChallengeRoutingResult - Offer a choice without skip among several enrolled methods`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        browserCanUsePasskey(true)

        assertEquals(
            MfaMethodSelection(
                methods = listOf(
                    AvailableMfaMethod(type = MfaMethodType.TOTP, page = InteractiveFlowStepPage.MfaTotpChallenge),
                    AvailableMfaMethod(type = MfaMethodType.PASSKEY, page = InteractiveFlowStepPage.MfaPasskeyChallenge)
                ),
                skippable = false
            ),
            manager.getChallengeRoutingResult(session, user)
        )
    }

    @Test
    fun `getChallengeRoutingResult - Auto-redirect to the one method left where the browser cannot use a passkey`() =
        runTest {
            coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns
                listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
            browserCanUsePasskey(false)

            assertEquals(
                MfaAutoRedirect(InteractiveFlowStepPage.MfaTotpChallenge),
                manager.getChallengeRoutingResult(session, user)
            )
        }

    @Test
    fun `getChallengeRoutingResult - Fail where the account holds only a passkey the browser cannot use`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.PASSKEY)
        browserCanUsePasskey(false)

        val exception = assertThrows<BusinessException> { manager.getChallengeRoutingResult(session, user) }

        assertEquals("flow.mfa.no_method_for_browser", exception.detailsId)
        assertEquals("description.flow.mfa.no_method_for_browser", exception.descriptionId)
        assertFalse(exception.recoverable)
    }

    @Test
    fun `getChallengeRoutingResult - Offer an empty choice where the account holds none`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns emptyList()

        assertEquals(
            MfaMethodSelection(methods = emptyList(), skippable = false),
            manager.getChallengeRoutingResult(session, user)
        )
    }

    @Test
    fun `isChoiceOffered - Offer the choice where the account holds several methods`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        sessionOfUser()
        browserCanUsePasskey(true)

        assertTrue(manager.isChoiceOffered(session))
    }

    @Test
    fun `isChoiceOffered - Offer no choice where the account holds a single method`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP)
        sessionOfUser()

        assertFalse(manager.isChoiceOffered(session))
    }

    @Test
    fun `isChoiceOffered - Offer no choice where the browser can use one of the methods the account holds`() = runTest {
        coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns listOf(MfaMethodType.TOTP, MfaMethodType.PASSKEY)
        sessionOfUser()
        browserCanUsePasskey(false)

        assertFalse(manager.isChoiceOffered(session))
    }

    @Test
    fun `isChoiceOffered - Offer the choice where the account holds none, so nothing passes a challenge for nothing`() =
        runTest {
            coEvery { mfaManager.findEnrolledMethodTypes(userId) } returns emptyList()
            sessionOfUser()

            assertTrue(manager.isChoiceOffered(session))
        }

    @Test
    fun `isChoiceOffered - Offer the choice where the session holds no account`() = runTest {
        every { session.userId } returns null

        assertTrue(manager.isChoiceOffered(session))
    }

    @Test
    fun `getChallengeableMethodTypes - Read none where the session holds no account`() = runTest {
        every { session.userId } returns null

        assertEquals(emptyList<MfaMethodType>(), manager.getChallengeableMethodTypes(session))
    }
}
