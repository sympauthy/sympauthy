package com.sympauthy.api.flow

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.exception.httpExceptionOf
import com.sympauthy.api.flow.mapper.LocaleResourceMapper
import com.sympauthy.api.flow.resource.LocaleResource
import com.sympauthy.api.util.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.LocaleClaimValueProvider
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.claim.model.Language
import com.sympauthy.business.flow.model.InteractiveFlow
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.securitycontext.edge.model.observedRequestOf
import com.sympauthy.security.StateAuthentication
import io.micronaut.http.HttpStatus
import io.mockk.Called
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class LocaleControllerTest {

    @MockK
    lateinit var claimManager: ClaimManager

    @MockK
    lateinit var localeProvider: LocaleClaimValueProvider

    @MockK
    lateinit var localeResourceMapper: LocaleResourceMapper

    @MockK
    lateinit var interactiveAuthFlowSessionControllerUtil: InteractiveAuthFlowSessionControllerUtil

    private val controller by lazy {
        LocaleController(
            claimManager, localeProvider, localeResourceMapper, interactiveAuthFlowSessionControllerUtil
        )
    }

    private val observed = observedRequestOf()

    @Test
    fun `listLocales - List the languages of the claim once the state resolves to an ongoing session`() = runTest {
        val claim = mockk<EnabledClaim>()
        val languages = listOf(mockk<Language>())
        val resources = listOf(mockk<LocaleResource>())
        // Matching only the observed request the controller bound is what proves it was threaded through.
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun<List<LocaleResource>>(
                eq("encoded-state"), refEq(observed), any()
            )
        } coAnswers {
            arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> List<LocaleResource>>(2)(
                mockk(), mockk()
            )
        }
        every { claim.dataType } returns ClaimDataType.LOCALE
        every { claimManager.findByIdOrNull("locale") } returns claim
        coEvery { localeProvider.listAvailableLocales(claim) } returns languages
        every { localeResourceMapper.toResources(languages) } returns resources

        val result = controller.listLocales(StateAuthentication("encoded-state"), observed, "locale")

        assertSame(resources, result)
    }

    @Test
    fun `listLocales - Answer not found for a claim that is not of type locale`() = runTest {
        val claim = mockk<EnabledClaim> {
            every { dataType } returns ClaimDataType.EMAIL
        }
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun<List<LocaleResource>>(
                any(), any(), any()
            )
        } coAnswers {
            arg<suspend (OnGoingInteractiveFlowSession, InteractiveFlow) -> List<LocaleResource>>(2)(
                mockk(), mockk()
            )
        }
        every { claimManager.findByIdOrNull("email") } returns claim

        val exception = assertThrows<LocalizedHttpException> {
            controller.listLocales(StateAuthentication("encoded-state"), observed, "email")
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
        verify { localeProvider wasNot Called }
    }

    @Test
    fun `listLocales - Read no claim when the state resolves to no ongoing session`() = runTest {
        coEvery {
            interactiveAuthFlowSessionControllerUtil.fetchOnGoingSessionThenRun<List<LocaleResource>>(
                any(), any(), any()
            )
        } throws httpExceptionOf(
            HttpStatus.BAD_REQUEST,
            "auth.interactive_flow_session.validate.wrong_signature",
            "description.oauth2.invalid_state"
        )

        val exception = assertThrows<LocalizedHttpException> {
            controller.listLocales(StateAuthentication("forged-state"), observed, "locale")
        }

        assertEquals("auth.interactive_flow_session.validate.wrong_signature", exception.detailsId)
        verify { claimManager wasNot Called }
    }
}
