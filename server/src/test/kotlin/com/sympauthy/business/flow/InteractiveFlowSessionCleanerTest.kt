package com.sympauthy.business.flow

import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionPasskeyChallengeRepository
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.flow.InteractiveFlowSessionSecurityContextRepository
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderRepository
import com.sympauthy.data.flow.step.confirm.InteractiveFlowSessionStepConfirmRepository
import com.sympauthy.data.flow.step.consent.InteractiveFlowSessionStepConsentRepository
import com.sympauthy.data.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import com.sympauthy.data.flow.step.mfaenrollment.InteractiveFlowSessionStepMfaEnrollmentRepository
import com.sympauthy.data.flow.step.passwordreset.InteractiveFlowSessionStepPasswordResetRepository
import com.sympauthy.data.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationRepository
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeRepository
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.validationcode.ValidationCodeRepository
import com.sympauthy.platform.telemetry.FlowMetrics
import com.sympauthy.platform.telemetry.JobMetrics
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.time.LocalDateTime
import java.util.*

@ExtendWith(MockKExtension::class)
class InteractiveFlowSessionCleanerTest {

    @MockK
    lateinit var sessionRepository: InteractiveFlowSessionRepository

    @MockK
    lateinit var oauth2Repository: InteractiveFlowSessionTypeOAuth2AuthorizeRepository

    @MockK
    lateinit var providerRepository: InteractiveFlowSessionProviderRepository

    @MockK
    lateinit var confirmRepository: InteractiveFlowSessionStepConfirmRepository

    @MockK
    lateinit var consentRepository: InteractiveFlowSessionStepConsentRepository

    @MockK
    lateinit var reauthenticationRepository: InteractiveFlowSessionStepReauthenticationRepository

    @MockK
    lateinit var passwordResetRepository: InteractiveFlowSessionStepPasswordResetRepository

    @MockK
    lateinit var linkProviderRepository: InteractiveFlowSessionStepLinkProviderRepository

    @MockK
    lateinit var securityContextRepository: InteractiveFlowSessionSecurityContextRepository

    @MockK
    lateinit var validationCodeRepository: ValidationCodeRepository

    @MockK
    lateinit var totpEnrollmentRepository: TotpEnrollmentRepository

    @MockK
    lateinit var mfaEnrollmentRepository: InteractiveFlowSessionStepMfaEnrollmentRepository

    @MockK
    lateinit var passkeyChallengeRepository: InteractiveFlowSessionPasskeyChallengeRepository

    @SpyK
    var flowMetrics = FlowMetrics(OpenTelemetry.noop())

    @SpyK
    var jobMetrics = JobMetrics(OpenTelemetry.noop())

    @InjectMockKs
    lateinit var cleaner: InteractiveFlowSessionCleaner

    private val expiredSessionId = UUID.randomUUID()

    @Test
    fun `clean - Remove everything referencing a session before the session`() = runTest {
        expiredSessions(expiredSessionId)

        val result = cleaner.clean()

        assertEquals(1, result.sessionCount)
        // One pair per dependency rather than one block over all of them: each has to precede the session
        // delete, and none of them is ordered against another.
        dependencyDeletes().forEach { dependency ->
            coVerifyOrder {
                dependency()
                sessionRepository.deleteByIds(listOf(expiredSessionId))
            }
        }
    }

    @Test
    fun `clean - Remove nothing when nothing expired`() = runTest {
        expiredSessions()

        val result = cleaner.clean()

        assertEquals(0, result.sessionCount)
        assertEquals(0, result.validationCodesCount)
    }

    @Test
    fun `clean - Count a session that expired unfinished under its type and the step it stalled on`() = runTest {
        expiredSessions(expiredSessionId) {
            InteractiveFlowSessionEntity(
                steps = arrayOf("CONFIRM", "REAUTHENTICATION", "MFA_ENROLLMENT"),
                flowType = "MFA_ENROLLMENT",
                initiatingClientId = "app",
                completedSteps = arrayOf("CONFIRM"),
                sessionDate = LocalDateTime.now(),
                expirationDate = LocalDateTime.now().minusHours(1)
            )
        }

        cleaner.clean()

        verify { flowMetrics.recordExpired("mfa_enrollment", "reauthentication", "app") }
    }

    @Test
    fun `clean - Do not count a session that ended before it expired`() = runTest {
        expiredSessions(expiredSessionId) {
            InteractiveFlowSessionEntity(
                steps = arrayOf("SIGN_IN"),
                flowType = "OAUTH2_AUTHORIZE",
                sessionDate = LocalDateTime.now(),
                expirationDate = LocalDateTime.now().minusHours(1),
                cancelDate = LocalDateTime.now().minusHours(2)
            )
        }

        cleaner.clean()

        verify(exactly = 0) { flowMetrics.recordExpired(any(), any(), any()) }
    }

    private fun dependencyDeletes(): List<suspend () -> Int> = listOf(
        { validationCodeRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { oauth2Repository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { providerRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { confirmRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { consentRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { reauthenticationRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { passwordResetRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { linkProviderRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { mfaEnrollmentRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { passkeyChallengeRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { securityContextRepository.deleteBySessionIdIn(listOf(expiredSessionId)) },
        { totpEnrollmentRepository.deleteByEnrollingSessionIdIn(listOf(expiredSessionId)) },
    )

    private fun expiredSessions(
        vararg ids: UUID,
        session: () -> InteractiveFlowSessionEntity = {
            InteractiveFlowSessionEntity(
                steps = arrayOf("SIGN_IN"),
                flowType = "OAUTH2_AUTHORIZE",
                sessionDate = LocalDateTime.now(),
                expirationDate = LocalDateTime.now().minusHours(1)
            )
        }
    ) {
        val sessions = ids.map { id -> session().apply { this.id = id } }
        val idList = ids.toList()
        coEvery { sessionRepository.findExpired() } returns sessions
        coEvery { validationCodeRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { oauth2Repository.deleteBySessionIdIn(idList) } returns 0
        coEvery { providerRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { confirmRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { consentRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { reauthenticationRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { passwordResetRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { linkProviderRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { mfaEnrollmentRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { passkeyChallengeRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { securityContextRepository.deleteBySessionIdIn(idList) } returns 0
        coEvery { totpEnrollmentRepository.deleteByEnrollingSessionIdIn(idList) } returns 0
        coEvery { sessionRepository.deleteByIds(idList) } returns ids.size
    }
}
