package com.sympauthy.business.flow

import com.sympauthy.business.exception.BusinessException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import java.util.*

/**
 * Every step and every type of flow reaching a handler the container published, and every step a credential is
 * applied under reaching its component.
 *
 * The registry holds no list of handlers or components: it is given every bean implementing each interface, so
 * one is wired up by existing. [InteractiveFlowHandlerRegistryTest] proves the lookup over a list it assembles, which
 * is complete by construction. What it cannot see is a handler the container leaves out, or a step or a type added
 * with none, so this holds the registry the container built rather than one a test assembled.
 */
@MicronautTest(environments = ["default", "test", "h2"], startApplication = false)
@ExtendWith(MockKExtension::class)
class InteractiveFlowStepWiringTest {

    @Inject
    lateinit var registry: InteractiveFlowHandlerRegistry

    @Inject
    lateinit var dispatcher: InteractiveFlowCredentialDispatcher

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
    fun `Every flow type resolves to the handler declaring it`() {
        val unresolvedFlowTypes = InteractiveFlowType.entries.filter { flowType ->
            try {
                registry.getForFlowType(flowType).flowType != flowType
            } catch (_: BusinessException) {
                true
            }
        }

        assertEquals(
            emptyList<InteractiveFlowType>(), unresolvedFlowTypes,
            "These types resolve to no handler declaring them, so the first session running one fails " +
                "when it completes."
        )
    }

    @Test
    fun `Every step the credential dispatch picks resolves to the component applying credentials under it`() {
        val stepsPicked = stepsPickedByDispatch()
        assertTrue(stepsPicked.isNotEmpty(), "The dispatch picked no step at all, so nothing here was checked.")

        val unresolvedSteps = stepsPicked.filter { step ->
            try {
                step !in registry.getCredentialApplierForStep(step).steps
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

    /**
     * Every step the dispatch picks while any step or none is current, for a session holding an account and for
     * one holding none and carrying any one step. Which steps a session holding an account carries is never read.
     */
    private fun stepsPickedByDispatch(): Set<InteractiveFlowStep> {
        val holdingNone = (InteractiveFlowStep.entries.map { listOf(it) } + listOf(emptyList())).map { carried ->
            mockk<OnGoingInteractiveFlowSession> {
                every { userId } returns null
                every { steps } returns carried
            }
        }
        val holdingOne = mockk<OnGoingInteractiveFlowSession> {
            every { userId } returns UUID.randomUUID()
        }
        val currents = InteractiveFlowStep.entries.map { InteractiveFlowCurrentStep(it, mockk(), mockk()) } + null
        return (holdingNone + holdingOne).flatMap { session ->
            currents.mapNotNull { current -> dispatcher.pickStepOrNull(session, current) }
        }.toSet()
    }
}
