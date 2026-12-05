package com.sympauthy.business.flow.type.linkprovider.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.manager.InteractiveFlowSessionManager
import com.sympauthy.business.flow.model.AuthorizationFlow
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.step.confirm.manager.InteractiveFlowSessionConfirmManager
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.flow.step.linkprovider.manager.InteractiveFlowSessionLinkProviderManager
import com.sympauthy.business.flow.step.reauthentication.manager.InteractiveFlowSessionReauthenticationManager
import com.sympauthy.business.user.manager.UserManager
import com.sympauthy.business.user.model.User
import com.sympauthy.business.user.model.UserStatus
import io.mockk.coEvery
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.net.URI
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class LinkProviderInteractiveFlowTypeManagerTest {

    @MockK
    lateinit var sessionManager: InteractiveFlowSessionManager

    @MockK
    lateinit var confirmManager: InteractiveFlowSessionConfirmManager

    @MockK
    lateinit var reauthenticationManager: InteractiveFlowSessionReauthenticationManager

    @MockK
    lateinit var linkProviderManager: InteractiveFlowSessionLinkProviderManager

    @MockK
    lateinit var userManager: UserManager

    @InjectMockKs
    lateinit var manager: LinkProviderInteractiveFlowTypeManager

    private val userId = UUID.randomUUID()
    private val user =
        User(id = userId, status = UserStatus.ENABLED, creationDate = LocalDateTime.now(), sessionId = null)
    private val returnUri = URI.create("https://client.example.com/linked")
    private val flow = mockk<AuthorizationFlow>()

    private fun stubStart(returnState: String?, initiatingClientId: String?): OnGoingInteractiveFlowSession {
        val newSession = mockk<OnGoingInteractiveFlowSession>()
        val withUser = mockk<OnGoingInteractiveFlowSession>()
        coJustRun { userManager.checkPromoted(userId) }
        coEvery {
            sessionManager.newSession(
                flowType = InteractiveFlowType.LINK_PROVIDER,
                steps = listOf(
                    InteractiveFlowStep.CONFIRM,
                    InteractiveFlowStep.REAUTHENTICATION,
                    InteractiveFlowStep.LINK_PROVIDER,
                ),
                initiatingClientId = initiatingClientId,
                flow = flow,
                handBack = InteractiveFlowHandBack(returnUri, InteractiveFlowRedirectType.PLAIN, returnState),
            )
        } returns newSession
        coEvery { sessionManager.setAuthenticatedUserId(newSession, userId) } returns withUser
        coEvery {
            confirmManager.setConfirm(withUser, ConfirmActionType.LINK_PROVIDER, initiatingClientId)
        } returns mockk()
        coEvery { reauthenticationManager.saveReauthentication(withUser, user) } returns mockk()
        coEvery { linkProviderManager.setLinkProvider(withUser, "target-provider", null) } returns mockk()
        return withUser
    }

    @Test
    fun `startLinkProviderSession - Builds a CONFIRM REAUTHENTICATION LINK_PROVIDER session and stores the intent`() =
        runTest {
            val withUser = stubStart(returnState = "xyz", initiatingClientId = "client-id")

            val result = manager.startLinkProviderSession(
                user = user,
                providerId = "target-provider",
                returnUri = returnUri,
                returnState = "xyz",
                flow = flow,
                initiatingClientId = "client-id",
            )

            assertSame(withUser, result)
            coVerify { confirmManager.setConfirm(withUser, ConfirmActionType.LINK_PROVIDER, "client-id") }
            coVerify { reauthenticationManager.saveReauthentication(withUser, user) }
            // A link a client starts is bound to no identity: it links whichever one the provider sends back.
            coVerify { linkProviderManager.setLinkProvider(withUser, "target-provider", null) }
        }

    @Test
    fun `startLinkProviderSession - Stores a null client id for an admin-initiated link`() = runTest {
        // Admin-initiated: the confirm record must carry a null client id (rendered as "an administrator").
        val withUser = stubStart(returnState = null, initiatingClientId = null)

        manager.startLinkProviderSession(
            user = user,
            providerId = "target-provider",
            returnUri = returnUri,
            returnState = null,
            flow = flow,
            initiatingClientId = null,
        )

        coVerify { confirmManager.setConfirm(withUser, ConfirmActionType.LINK_PROVIDER, null) }
    }

    @Test
    fun `startLinkProviderSession - Refuses an account a sign-up has not finished`() = runTest {
        val refusal = mockk<BusinessException>()
        coEvery { userManager.checkPromoted(userId) } throws refusal

        assertSame(
            refusal,
            assertThrows<BusinessException> {
                manager.startLinkProviderSession(user, "target-provider", returnUri, null, flow, "client-id")
            },
        )

        coVerify(exactly = 0) { sessionManager.newSession(any(), any(), any(), any(), any(), any(), any()) }
    }
}
