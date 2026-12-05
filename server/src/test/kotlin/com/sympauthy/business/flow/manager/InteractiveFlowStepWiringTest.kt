package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowStep
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Every step reaching a handler the container published, and every step a credential is applied under
 * reaching its component.
 *
 * The registry holds no list of handlers or components: it is given every bean implementing each interface, so
 * one is wired up by existing. [InteractiveFlowHandlerRegistryTest] proves the lookup over a list it assembles, which
 * is complete by construction. What it cannot see is a handler the container leaves out, or a step added
 * with none, so this holds the registry the container built rather than one a test assembled.
 */
@MicronautTest(environments = ["default", "test", "h2"], startApplication = false)
class InteractiveFlowStepWiringTest {

    @Inject
    lateinit var registry: InteractiveFlowHandlerRegistry

    @Test
    fun `Every flow step resolves to the handler declaring it`() {
        val unresolvedSteps = InteractiveFlowStep.entries.filter { step ->
            try {
                registry.getForStep(step).step != step
            } catch (_: BusinessException) {
                true
            }
        }

        assertEquals(
            emptyList<InteractiveFlowStep>(), unresolvedSteps,
            "These steps resolve to no handler declaring them, so the first session carrying one fails " +
                "when it is advanced."
        )
    }

    @Test
    fun `Every step the credential dispatch picks resolves to the component applying credentials under it`() {
        val purposesPicked = listOf(
            InteractiveFlowStep.REAUTHENTICATION,
            InteractiveFlowStep.OAUTH2_AUTHORIZE,
            InteractiveFlowStep.LINK_PROVIDER
        )
        val unresolvedSteps = purposesPicked.filter { step ->
            try {
                registry.getCredentialApplierForStep(step).step != step
            } catch (_: BusinessException) {
                true
            }
        }

        assertEquals(
            emptyList<InteractiveFlowStep>(), unresolvedSteps,
            "These steps resolve to no component applying a credential, so the first credential verified " +
                "while one drives a session fails."
        )
    }
}
